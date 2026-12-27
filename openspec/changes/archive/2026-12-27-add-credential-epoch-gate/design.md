# Design: add-credential-epoch-gate

## 方案概述

给"凭据"加一个可比较的**代次**：`users.passwordChangedAt` 记录该账户最近一次改密的 UTC 时刻，
access 的 `iat` 是它的签发时刻。二者同源（都是应用侧 `Instant.now()`），所以"这张票是不是改密前
签的"退化成一次整数比较。判定不新增 DB 往返——R9 状态闸门本来就**每个携带 access 的请求现读一次
`users`**（`AuthStatusGate.statusOf`），把那条 SQL 多取一列即可。旧票 401 `TOKEN_INVALID`，字节与
既有失效凭据同形，不新增错误码。

## 关键决策

| # | 决策 | 备选 | 选择理由 |
|---|---|---|---|
| D1 | `passwordChangedAt DATETIME(3) NULL`，`AFTER passwordHash`，无索引、无回填 | `NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` / 建索引 | 纯加列（V9 `transport`、V18 `description` 同法）对既有路径零冲击；`NOT NULL` 会被迫给存量行编一个"改密时刻"，那是假事实。列只按主键取（`WHERE id = ?`），永不做谓词，索引纯属装饰。号位取 21：`db/seed` 占了 17/19，migration 现最大 20，21 两边都不撞 |
| D2 | **只有 `changePassword` 写这一列**；注册不写（留 NULL）；V21 零回填 | 注册时写 `= createdAt`，V21 回填存量行 `= createdAt` | 注册写 `createdAt` 会**当场自杀**：注册即签发 access（`AuthService.register` → `issueSession`），那张票的 `iat` 与 `createdAt` 同秒，配上 D3 的 `<=` 就是"注册返回的 token 立刻失效"。而这一列的语义本就是"最近一次**变更**的时刻"——注册不是变更，没有历史票要吊销。NULL 因此是准确语义而非妥协：只有一个代次，闸门不加严 |
| D3 | 判据 `passwordChangedAt != null && claims.iat() <= passwordChangedAt.getEpochSecond()` → 拒 | 用严格 `<` | `iat` 只有秒精度（`JwtService.java:66` `clock.instant().getEpochSecond()`），同秒内谁先谁后不可判定。`<` 的失败方向是**漏杀**：旧票若与改密同秒签发，会一路活到自己的 `exp`——那是一整个 15 分钟窗口，正是本 change 要关的东西。`<=` 的失败方向是**误杀**：改密后同一秒重登拿到的新票被判废，代价是一次重登。两边后果不对称，取保守侧 |
| D4 | `AuthStatusGate.gateOf(userId)` 返回 `record Gate(UserStatus status, Instant passwordChangedAt)`，同一条 SQL 取两列；`statusOf` 委托 `gateOf` | 闸门里再发一次 `SELECT passwordChangedAt …` | R9 已经把"每请求现读 users"定成事实（S9.6），加一次往返就是让 R13 的成本翻倍去买一个本来就在同一行里的列。`assertActive` 走 `statusOf` → 自动继承，`AuthController.refresh`（`:115`）等调用点零改动 |
| D5 | 豁免面 = 状态闸门的豁免面，不扩：`logout` 恒 204 照旧、`email-verification/send` 的 `EMAIL_UNVERIFIED` 例外**不**外溢到代次判定 | send 也豁免代次 | send 的豁免理由是"未验证态不能把自己锁死在验证入口外"，与凭据代次无关；而一个**改密前**签的旧 access 本来就不该再有能力触发任何端点，包括再发一封验证邮件 |
| D6 | 401 复用 `{"code":"TOKEN_INVALID","message":AuthStatusGate.TOKEN_INVALID_MSG}` | 新增 `CREDENTIAL_REVOKED` 之类 | 零新增顶层错误码是仓库纪律；且对外的可区分信号本身就是探测面（"这张票是被改密废的还是自己过期的"不值得告诉客户端）。`error-codes.md:14` 该行的产生方补记新路径即可 |

## 数据/接口形状

```sql
-- V21__credential_epoch.sql（全量）
ALTER TABLE users
    ADD COLUMN passwordChangedAt DATETIME(3) NULL
        COMMENT '凭据代次：最近一次改密的 UTC 时刻；NULL=该账户从未改密（R13）'
        AFTER passwordHash;
```

```java
// AuthStatusGate：一次查询同时供给状态判定与代次判定
public record Gate(UserStatus status, Instant passwordChangedAt) {}

public Gate gateOf(String userId) {
    List<Gate> rows = jdbc.query(
        "SELECT status, passwordChangedAt FROM users WHERE id = ?",
        (rs, i) -> new Gate(UserStatus.fromDb(rs.getString("status")),
                            rs.getTimestamp("passwordChangedAt") == null ? null
                                : rs.getTimestamp("passwordChangedAt").toInstant()),
        userId);
    return rows.isEmpty() ? new Gate(UserStatus.DELETED, null) : rows.get(0);   // 账户不存在与已注销同形（S9.3）
}

public UserStatus statusOf(String userId) { return gateOf(userId).status(); }
```

```java
// JwtAuthFilter：挂在既有状态裁决之后、同一 if 块内（logout 豁免因此自动继承）
AuthStatusGate.Gate gate = statusGate.gateOf(claims.sub());
// …既有 rejectionFor(gate.status(), …) 判定不变…
if (gate.passwordChangedAt() != null
        && claims.iat() <= gate.passwordChangedAt().getEpochSecond()) {
    rejectTokenInvalid(response);   // {"code":"TOKEN_INVALID","message":TOKEN_INVALID_MSG}
    return;
}
```

判定顺序（本 change 只插入一条、不改既有次序）：
`R7 限流 429` → `状态闸门锁（423/403/401）` → **`代次闸门 401 TOKEN_INVALID`（新）** → 业务处理。
代次判定排在状态裁决之后是刻意的：`locked`/`email_unverified`/`deleted` 携带的是**各自专属**的状态码，
不该被一个更"通用"的 401 抢先抹掉（与 R9 S9.5 的顺序裁决纪律同构）。

`AuthService.changePassword` 的写面（`:231-233`）：

```java
Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
jdbc.update("UPDATE users SET passwordHash = ?, passwordChangedAt = ?, updatedAt = ? WHERE id = ?",
        hasher.hash(newPassword), Timestamp.from(now), userId);
```

同一次 `now` 同时供 `passwordChangedAt` 与 `updatedAt`——两个列必须是同一个时刻，否则"改密时刻"
出现第二个事实源。`logoutAllFor(userId)` 紧随其后（既有），两条通道在同一请求内推进。

## 边界与失败模式

- **DB 故障**：`gateOf` 向上抛，fail-closed——与 R9 既有语义一致（不缓存、不放行）。
- **账户不存在 / 已注销**：`gateOf` 落 `DELETED`，`passwordChangedAt` 取 `null`；401 由状态裁决
  先行发出，代次判定不参与（不会把 `AUTH_REQUIRED` 换写成 `TOKEN_INVALID`，S9.3 防探测字节不变）。
- **同秒重登**（D3 的误杀面）：新 access 被 401 → BFF `bff.ts:179-191` 走单次 `refreshOnce` →
  改密时全族 rt 已吊销 → `refreshDenied` 清 Cookie → 前端回登录页。重试恰一次、无循环；
  再登一次即拿到落在更晚秒的新票，收敛。
- **`/api/v1/auth/logout`**：恒 204（S4.2 幂等）不因代次判定变化。
- **`refresh` 端点自身**：不需改动。改密已把全族 rt 吊销，`rotateRefresh` 无从签发新 access；
  故代次闸不在 refresh 路径上重复设防。
- **V21 之前的存量行**：NULL → 闸门不加严，行为逐字节不变（S13.3）。
- **直连 SQL 改 `passwordHash`**（绕过应用）：`passwordChangedAt` 不推进 → 旧票仍可用。这是
  NULL 语义的已知边界，登记在 spec 里不假装覆盖；生产路径的唯一写者是 `changePassword`。

# Delta: articles

## MODIFIED Requirements

### Requirement: R8 文章公开读的匿名放行与三把独立限流桶

系统 SHALL 在 `SecurityConfig.PERMIT_ALL_GET` 显式登记 `/api/v1/articles/*/comments` 与
`/api/v1/article-comments/*/replies`（Ant 语义匹配不到多尾段，漏登记即游客 401）；写侧
（POST 评论、DELETE 评论、投票、收藏）SHALL NOT 出现在任何匿名清单内。
系统 SHALL 使用三把**独立**限流桶，键为登录态 `u:<sub>`、游客 `ip:<连接源地址>`（取址唯一经
`common/ClientIp.of`，即 `getRemoteAddr()`；SHALL NOT 采信 `X-Forwarded-For`，见 security-hardening R2）：
`article-read`（120/分，覆盖列表、详情、评论列表、回复列表四条公开读）、
`article-comment`（10/分，覆盖 POST 评论与 DELETE 评论）、
`article-engagement`（60/分，覆盖 vote PUT/DELETE、favorite POST/DELETE、engagement GET）。
三桶阈值经 `app.rate-limit.article-*-per-min` 配置。三桶与 posts 侧 `commentLimiter`/
`engagementLimiter` 及 auth 全局桶**预算互不挤占**。超限返回 429 `RATE_LIMITED` 并带 `Retry-After` 头。

#### Scenario: S8.1 游客可读两条多尾段读面
- **WHEN** 游客 GET 评论列表与回复列表
- **THEN** 均 200（不因未登记而 401）

#### Scenario: S8.2 评论桶打满
- **WHEN** 同一用户在 1 分钟内发第 11 条评论
- **THEN** 429 `RATE_LIMITED` + `Retry-After`；第 10 条仍 201；评论桶不影响投票/收藏桶

#### Scenario: S8.3 参与桶打满
- **WHEN** 同一用户 1 分钟内第 61 次落在投票/收藏/engagement 任一面
- **THEN** 429 `RATE_LIMITED`，而同时发评论仍 201（两桶独立）

#### Scenario: S8.4 读桶打满覆盖四条公开读
- **WHEN** 同一键（游客同一 IP 或同一登录用户）1 分钟内第 121 次请求落在四条公开读任一面
- **THEN** 429；其余三条公开读同键同窗内同样 429（同桶证据）

#### Scenario: S8.5 与 posts 侧预算隔离
- **WHEN** 同一用户先把 posts 评论桶（`comment-per-min`）打满，再发文章评论
- **THEN** 文章评论仍 201（两资源不共用桶，拒共桶判例同 `add-todo-list`）

#### Scenario: S8.6 键维度区分
- **WHEN** 游客 A 与游客 B（不同**连接源地址**）各自打读桶；登录用户 U 打满 `u:U`
- **THEN** A 打满不影响 B；游客打满不影响 U（键规则 `ip:` 与 `u:` 互不影响）；
  同一连接源伪造不同 `X-Forwarded-For` 头 SHALL NOT 产生新桶

## ADDED Requirements

### Requirement: R11 coverImage scheme 白名单与写身码点长度口径

写体 `coverImage` 非空时 SHALL 以 `https://` 开头（判据与 `avatarUrl` 同源），违例 400
`VALIDATION_FAILED`（`field=coverImage`）；空串/缺省允许（现状语义不变）。
`title`/`content`/`coverImage` 的长度校验 SHALL 按 Unicode 码点计数（与全仓其余长度判据同口径，
MySQL utf8mb4 `VARCHAR(n)` 按码点计量），SHALL NOT 按 UTF-16 code unit 计数。

#### Scenario: S11.1 非 https scheme 拒绝
- **WHEN** 发帖/改帖 body 含 `"coverImage":"javascript:alert(1)"` 或 `"data:text/html,…"`
- **THEN** 400 `VALIDATION_FAILED`（`field=coverImage`），零落库

#### Scenario: S11.2 https 与缺省通过
- **WHEN** `coverImage` 为 `https://` 前缀且 ≤ 长度上限，或缺省/空串
- **THEN** 写侧行为与既有一致（201/200，DTO 形状不变）

#### Scenario: S11.3 增补平面字符按码点计数
- **WHEN** title 由恰好等于上限数量的 emoji（每枚 2 个 UTF-16 code unit）组成
- **THEN** 通过长度校验（码点计数=上限）；再多一枚才 400——旧口径（UTF-16）会整串误拒

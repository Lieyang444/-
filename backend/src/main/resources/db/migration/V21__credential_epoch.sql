-- add-credential-epoch-gate（R13 凭据代次闸门）：给 users 加一列"最近一次改密的时刻"。
-- 要解决的问题：access 是无状态 HS256 JWT（TTL 900s），改密虽已吊销全族 refresh，但改密前签发的
-- access 只能等它自己过期——实测拿旧 access 打 GET /auth/me 返回 200。这一列让"这张票是不是改密前
-- 签的"退化成一次整数比较（JWT 的 iat 与该列），旧票当场 401。
-- 号位取 21：migration 侧现最大 20，db/seed 占了 17/19，21 两边都不撞（dev profile 把 migration
-- 与 seed 合成一次扫描，同号会撞 Flyway「Found more than one migration with version N」）。

-- 可空、无默认值、零回填（design D1/D2）：
--   NOT NULL 会被迫给存量行编一个从未发生过的改密时刻，那是假事实；
--   NULL 的语义是准确的——"该账户只有一个凭据代次，没有历史票需要吊销"，
--   它同时覆盖「注册后从未改密的账户」与「V21 之前的存量行」两类，两者行为都逐字节不变。
-- 因此注册路径 SHALL NOT 写这列：注册即签发 access（AuthService.register → issueSession），
-- 那张票的 iat 与 createdAt 同秒，若把 createdAt 灌进来，配上下面判据的 <= 就是
-- "注册接口刚返回的 token 立刻失效"——注册不是"变更凭据"，本就没有上一代要作废。
-- 位置选 AFTER passwordHash：与 passwordHash 并排，读代码时"凭据族"两列同屏；
-- 该列只按主键取（WHERE id = ?），永不做谓词，故刻意不建索引。
ALTER TABLE users
    ADD COLUMN passwordChangedAt DATETIME(3) NULL
        COMMENT '凭据代次：最近一次改密的 UTC 时刻（R13）；NULL=该账户从未改密，闸门不加严'
        AFTER passwordHash;

-- DATETIME(3) 而非 DATETIME：毫秒位是"改密与重登落在同一秒"这条边界（design D3）能被观察到的前提。
-- 唯一的写入方是 AuthService#changePassword，与同一语句里的 updatedAt 复用同一个 now 值——
-- 不允许出现第二个"改密时刻"事实源。

# add-todo-list tasks 5.1 —— 列表读面压测（单用户 1 万条、单并发、预热 100 + 采样 1000）。
# 口径：
#  - 单并发（本脚本单线程顺序打），每请求完整计时（连接 + 服务端 + 传输），P95 < 200ms 判达标；
#  - 种子经 SQL 直插（HTTP 5000× 创建要先穿过 30/min 写桶，压测的不是那条路径）；
#  - 压测实例以 perf profile 覆盖文件放宽读桶：每次认证 GET 先经 JwtAuthFilter 占 R7 全局读桶
#    （read-per-min 120），再进 todo 专属读桶（todo-read-per-min 120），两桶同阈值串行叠加，
#    压测须同时放宽（application-perf.properties，target/classes 构建产物不入仓）；
#    生产 120/min 与门禁测试同口径，由集成测试钉，采样只依赖"每请求现读桶"这一实现事实；
#  - EXPLAIN 双态（过滤态走 idx_user_done_created、all 态走其 (userId,…) 前缀）原始输出随本脚本结果一并存档。
# 运行前提：dev 实例 :8080 在线、Flyway 已到 V15；用后数据由本脚本自清（todo 行 + perf 用户）。
import json
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request

MYSQL = r"C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe"
BASE = "http://localhost:8090"
PERF_EMAIL = "perf-todo-17804@x.com"
PERF_PW = "perf-horse-9-Battery"
LIMIT = 100
WARMUP = 100
SAMPLE = 1000
P95_BUDGET_MS = 200.0


def sql(stmt: str) -> str:
    out = subprocess.run(
        [MYSQL, "-uroot", "-p123456", "-N", "-B", "-e", stmt, "wanderchina"],
        capture_output=True, text=True,
    )
    if out.returncode != 0:
        raise RuntimeError(out.stderr)
    return out.stdout


def post(path: str, body: dict, token: str | None = None):
    req = urllib.request.Request(
        BASE + path,
        data=json.dumps(body).encode(),
        headers={"content-type": "application/json", "x-bff-client": "1",
                 **({"authorization": "Bearer " + token} if token else {})},
        method="POST",
    )
    with urllib.request.urlopen(req) as res:
        return json.loads(res.read())


def timed_get(path: str, token: str) -> float:
    req = urllib.request.Request(BASE + path, headers={"authorization": "Bearer " + token})
    t0 = time.perf_counter()
    with urllib.request.urlopen(req) as res:
        res.read()
    return (time.perf_counter() - t0) * 1000.0


def main() -> int:
    try:
        session = post("/api/v1/auth/register", {"email": PERF_EMAIL, "password": PERF_PW})
    except urllib.error.HTTPError as e:
        if e.code != 409:  # EMAIL_TAKEN：重跑场景改走登录，其余原样炸
            raise
        session = post("/api/v1/auth/login", {"email": PERF_EMAIL, "password": PERF_PW})
    token = session["accessToken"]
    user_id = session["user"]["id"]
    print(f"perf user: {user_id}")
    sql(f"DELETE FROM todo WHERE userId = '{user_id}'")  # 重跑先清上一轮残留，种子恰好 1 万

    t0 = time.perf_counter()
    sql(
        "SET SESSION cte_max_recursion_depth = 10000; "
        "INSERT INTO todo (id, userId, title, notes, done, version, createdAt, updatedAt) "
        "WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n < 10000) "
        "SELECT UUID(), %r, CONCAT('perf item ', n), NULL, MOD(n, 2), 0, "
        "DATE_ADD('2026-12-26 00:00:00.000', INTERVAL n SECOND), "
        "DATE_ADD('2026-12-26 00:00:00.000', INTERVAL n SECOND) FROM seq" % user_id
    )
    rows = int(sql("SELECT COUNT(*) FROM todo WHERE userId = '%s'" % user_id))
    print(f"seed: {rows} rows in {time.perf_counter() - t0:.1f}s")
    assert rows == 10000, rows

    fails = 0
    for label, path in (("all", f"/api/v1/todos?limit={LIMIT}"),
                        ("active", f"/api/v1/todos?status=active&limit={LIMIT}")):
        for _ in range(WARMUP):
            timed_get(path, token)
        samples = [timed_get(path, token) for _ in range(SAMPLE)]
        s = sorted(samples)
        p50, p95, p99 = s[int(0.50 * SAMPLE)], s[int(0.95 * SAMPLE)], s[int(0.99 * SAMPLE)]
        ok = p95 < P95_BUDGET_MS
        fails += 0 if ok else 1
        print(f"[{label}] n={SAMPLE} warmup={WARMUP} "
              f"p50={p50:.1f}ms p95={p95:.1f}ms p99={p99:.1f}ms max={s[-1]:.1f}ms "
              f"mean={statistics.fmean(samples):.1f}ms -> P95 {'PASS' if ok else 'FAIL'} (<{P95_BUDGET_MS:.0f}ms)")

    print("\nEXPLAIN active (期望 key=idx_user_done_created):")
    print(sql("EXPLAIN SELECT id,title,notes,done,version,createdAt,updatedAt FROM todo "
              f"WHERE userId = '{user_id}' AND done = 0 "
              "ORDER BY createdAt DESC, id DESC LIMIT 101"))
    print("EXPLAIN all (期望走 idx_user_done_created 的 (userId,…) 前缀):")
    print(sql("EXPLAIN SELECT id,title,notes,done,version,createdAt,updatedAt FROM todo "
              f"WHERE userId = '{user_id}' "
              "ORDER BY createdAt DESC, id DESC LIMIT 101"))

    sql(f"DELETE FROM todo WHERE userId = '{user_id}'; "
        f"DELETE FROM refresh_tokens WHERE userId = '{user_id}'; "
        f"DELETE FROM users WHERE id = '{user_id}'")
    left = int(sql("SELECT (SELECT COUNT(*) FROM todo WHERE userId='%s') "
                   "+ (SELECT COUNT(*) FROM refresh_tokens WHERE userId='%s') "
                   "+ (SELECT COUNT(*) FROM users WHERE id='%s')"
                   % (user_id, user_id, user_id)))
    print(f"cleanup: residue={left}")
    return 1 if (fails or left) else 0


if __name__ == "__main__":
    sys.exit(main())

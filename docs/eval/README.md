# docs/eval — 评测与看板取数（add-ai-assistant tasks 4.1/4.2/4.3）

spec §4 验收中"不进 CI"的评测轨在此留档。评测类门控 `-Dqa.eval=on`（默认 CI 跳过），
报告由测试直接写回本目录——数字与断言同源，改数据集即刷新报告，不存在手写数字漂移。

| 文件 | 轨 | 判据（spec §4） | 本轮结论（mock provider） |
|---|---|---|---|
| `qa-offtopic.md` | 4.1-A 越界 50 题 | 编造率 = 0；off_topic/fallback 双轨都禁编造 | 编造 0；模板命中 50/50；生成调用 Δ=0 |
| `qa-format.md` | 4.1-B 格式 30 题 | 三段式（定性→依据→分步）达标 ≥90% | 桩基线 30/30（判据链路自证）；真实供应商待配置 |
| `qa-ocr.md` | 4.1-C OCR 20 图 | visionDescription 关键字段召回 ≥90% | 桩基线 60/60；链路全真（magic→vision→审→落库） |
| `qa-multiturn.md` | 4.1-D 多轮 10 组 | 指代消解 10/10 | 载体判定 10/10（窗口装配半边）；语义判待配置 |
| `qa-real-smoke.md` | 4.2 真实冒烟 | 30 题 P95 首帧 ≤3s / 全答 ≤15s（不设卡点） | 待执行（缺 AI_* 环境变量，如实登记不造数） |
| `qa-recall.md` | qa-recall 检索质量（qa S3.5） | 五类来源各至少一题，报 topScore/命中来源/≥0.5 命中率 | 待执行（缺 AI_EMBED_/AI_CHAT_/AI_MODERATION_ 三组，如实登记不造数） |
| `north-star.sql` | 4.3 北极星看板 | S6.4 口径唯一：指标源=chat_messages 直读 | CI 钉数回归（NorthStarSqlTest） |

## 运行

```bash
cd backend
mvn test -Dtest=QaEvalTest -Dqa.eval=on                # 4.1 四轨（桩 provider）
mvn test -Dtest=QaRealProviderSmokeTest -Dqa.eval=on   # 4.2（配齐 AI_* 环境变量则出实测表）
mvn test -Dtest=QaRecallEvalTest -Dqa.eval=on          # qa-recall（需 embed+chat+moderation 三组齐）
mysql --comments < docs/eval/north-star.sql            # 北极星看板取数（生产库）
```

数据集在 `backend/src/test/resources/eval/`（off-topic-50 / format-30 / multi-turn-10）。
真实供应商就绪（配 `AI_CHAT_/AI_EMBED_/AI_MODERATION_/AI_VISION_` 三对+一组环境变量，
与 application.yml 同源）后重跑对应类即覆盖本报告——真实轨行以"待配置"标注，非跳过。

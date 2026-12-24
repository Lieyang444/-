# Tasks: add-ai-assistant

> TDD；mock provider（固定延迟/响应）承担全部 CI 断言。评测集离线跑独立于 check.sh。

## 1. 后端 — 数据与主链路

- [x] 1.1 迁移：`chat_sessions/chat_messages/chat_images/ai_query_log/doc_embeddings`（Flyway V3__ai.sql） — 验证：空库可重放；FK/索引齐备
  > 号位顺延登记：V3/V4/V5/V6 已占用（seed 共享版本空间），schema 取 V7__ai.sql；doc_embeddings 由
  > guides V3 提前建（V3 尾注判例）不再重复建表。先红（BadSqlGrammar）后绿：SchemaMigrationTest 7/7
  > （FK RESTRICT 实测、CHECK 反馈只挂 assistant、四索引、AUTO_INCREMENT 不回卷）；全量 130/130（6a58ad3）。
- [x] 1.2 首日验证：SimpleVectorStore+表持久化 跑通 400-chunk 暴力检索 <10ms；顺带记录 MySQL 8.4.9 VECTOR 可用性结论 — 验证：基准报告贴 PR，更新本 proposal 裁决 1
  > 真库基准（qa/VectorSearchBenchmarkTest，固定种子可复现，宽界护栏进 CI）：**P50=0.304ms / P95=0.895ms**
  > （<10ms 达标，余量 11×）；快照装载 331ms 仅换版发生。VECTOR 实测不存在（`VECTOR(3)`→1064、
  > `VECTOR_DIM()`→1305，8.4.9）——JSON+应用层余弦为一期唯一且足够选项。数字与实施口径（不引
  > Spring AI 依赖、手写 OpenAI 兼容客户端、HttpServer 桩=mock provider）已回写 proposal 裁决①③。
- [x] 1.3 SSE 事件协议实现（meta/delta/citations/done/error + 15s ping） — 验证：契约测试逐事件断言顺序与 schema
  > AskContractTest 6/6（帧格式 `data: {json}\n\n`/`: ping`、meta→delta*→citations→done 顺序、judgment
  > 优先级 限流→MALFORMED→UNKNOWN_FIELD→审核、409/429）。两个框架级陷阱登记：①Spring 7.1
  > `ServletServerHttpResponse.getBody()` 默认 `nonFlushing` 包装吞 flush（SSE 全量缓冲到流末，
  > curl TTFB≈total 实测），AskController 以 FilterOutputStream→`resp.flushBuffer()` 直通；②Security 7
  > 安全链覆盖 ASYNC dispatch 而 JwtAuthFilter 不再参与二次派发 → `dispatcherTypeMatchers(ASYNC).permitAll()`
  > （首次 REQUEST 仍完整认证）。慢流回归护栏=AskFlowTest.slowStream（firstFrameMs « total）。
- [x] 1.4 ask 主链路：隐式建档、10 条窗口 Prompt、三段式 Prompt 模板、mock provider 流式 — 验证：S1 组绿；同会话指代消解用例（"that museum"）
  > AskFlowTest 6/6：隐式建档（首问无 sessionId 自动建会话）、同会话并发 409 ASK_IN_PROGRESS（AskLocks）、
  > 10 条窗口（DESC LIMIT 10 + 现问必入窗）、标题=首消息剥 \r\n 取 60 码点、1.4 验收
  > sameSessionFollowUpPromptCarriesPreviousTurn（第二轮 prompt 含前轮问答+当前问）。
  > 全量 142/142（含修 guides 时代 GuideCursorTest.tampered 1/16 空篡改 flake）。
- [x] 1.5 RAG：消费者侧检索（topK5/0.5）、引用去重合并、citations 落库与事件 — 验证：S3 组绿（含下线语料引用 404 前端契约）
  > RagSearchService（应用层暴力余弦，MAX(indexVersion) 快照=单一版本 S3.4，装载仅换版发生）+
  > CitationComposer（≥0.5 去重 top5 / 卡片池 ≥0.3 取 card ≤3，降序首见即最高分）。AskRagTest：
  > answered 引用五字段+去重+降序+chat_messages.citations 快照落库+log hit/topScore；版本一致性
  > （旧版更高分不混入）。标题/slug 现库解析，文档已物理清理→本轮跳过（幻影不进引用；历史快照
  > 不回改+前端 404 灰卡为 S3.3 另一半，前端挂接在 3.x）。embed 未配置/失败=无命中轨一降级（不开 5xx）。
- [x] 1.6 兜底双轨：0.3 阈值卡片池回落 + "not sure" 模板 + 越界拒答话术 + offTopic/fallback 落日志 — 验证：S4 组绿
  > 判定序 off_topic(S4.2)→无命中(S4.1)→生成：越界零 RAG 零生成（embedCalls=0 断言）；模板话术
  > 服务端英文定稿（前端 i18n key 20-7 登记）。TopicGate 本地启发式裁决①：越界特征∧无旅行信号
  > 才拒，旅行信号一票放行（误判偏向轨一）；验收兜底=20-8 越界 50 题编造率 0。
  > AskRagTest S4 双轨 3 用例 + TopicGateTest 3 组；log finishReason=fallback/off_topic、topScore
  > 口径（无检索 NULL）。全量 150/150。

## 2. 后端 — 审核/图片/反馈

- [x] 2.1 输入审核（文本+OCR 文）+ fail-closed 全链路 — 验证：审核 mock down 用例零泄漏（输出被截停、无新 token）
  > ModerationService（OpenAI 兼容 /moderations，embed 同判例：零 SDK/每调用现读/未配置=审不了）三态归一
  > PASS/REJECTED/UNAVAILABLE，永不抛异常。输入侧命中/不可用/未配置 → 同码 400 MODERATION_REJECTED 固定
  > 文案、SSE 前封套退出、不建会话不发消息（PassThrough 端口已删=强制闭环兑现）；但观测全量落——
  > 拒绝留痕 ai_query_log(sessionId NULL 预留态、moderationFlag=1、finishReason='rejected'，建表注释专为
  > 拒绝预留此态×§2 观测含失败），断言在 AskModerationTest 用例一。
  > 三场景零泄漏（§4）：5xx/超时(timeout-ms 判据)/畸形 200 全部 UNAVAILABLE，哨兵 LEAK-58d3 断言不出现
  > 在响应或流中。OCR 文送审复用同一 moderate() 入口，2.3 已接入上传链（提取文非 PASS → 400 不落库，
  > ChatImageTest 断言送审 input=vision 提取文而非图片本体）。
- [x] 2.2 输出按句缓冲审查 + `moderated` 事件 + 截断落库标记 — 验证：命中句后续内容零下发
  > SentenceBuffer：终止符+空格切句（尾随空格入句 → delta 拼接与 LLM 原始流逐字节一致），流末余段=末句
  > EOS 送审。每句 PASS 才 delta；REJECTED → 截停 + moderated{OUTPUT_MODERATED} + done{moderated}，落库
  > 文本=已冲刷句、moderated=1、truncated=1、citations='[]'（流未发帧与落库同形，A-三方对照不破）；
  > UNAVAILABLE → error{MODERATION_UNAVAILABLE} 后关闭（无 done），已冲刷保留 moderated=false，log
  > finishReason 截 VARCHAR(16)="moderation_unava"。首 token 观测=首个过审句冲刷（裁决②）。
  > AskModerationTest 7 用例 + happyPath 帧序 3delta→2 句（拼接文本不变）。全量 157/157。
- [x] 2.3 图片上传端点：jpg/png/≤10MB/归属/TTL 清理 job + vision 描述提取 — 验证：S5 组矩阵绿
  > POST /api/v1/chat/images（multipart 字段 file）。校验顺序即无半状态：大小(>10MB→413 IMAGE_TOO_LARGE，
  > 容器 11MB 双保险=MaxUploadSizeExceededException 同码)→magic(FFD8FF/89504E47→mime 结论，不信任客户端
  > 声明；不符→400 INVALID_IMAGE 且 vision 未调)→ImageIO 解码探针→VisionClient 提取(OpenAI 兼容非流式
  > data-URL；失败/未配置→502 LLM_UNAVAILABLE)→提取文送审(非 PASS→400 不落库)→INSERT(expiresAt=now+30d)。
  > TTL job @Scheduled 每小时：派生表圈"过期且无消息引用"孤儿每轮 500 删；被历史引用行保留=FK RESTRICT
  > 灰带登记。ask 挂图：归属+expiresAt 检查(过期=IMAGE_NOT_FOUND 同形)、user 行 imageId 置位、
  > lastWindow LEFT JOIN 以 "[uploaded image description]" 代图进 prompt（含往轮，本体永不进）。
  > ChatImageTest 10 用例（201 链/mime/GIF 伪装/坏流/413/502/审拒/prompt 代图/过期/他人/TTL 矩阵）。
- [x] 2.4 反馈端点：一次性、unsolved 必选原因、跨用户 404 — 验证：S6 组绿；北极星 SQL 出数与手工核对一致
  > POST /api/v1/chat/messages/{id}/feedback 原始体手解(S8.3 UNKNOWN_FIELD)：solved=true 带 reason→400、
  > solved=false 缺/非法枚举→400 VALIDATION_FAILED、非 assistant/非本人/不存在→同形 404 MESSAGE_NOT_FOUND
  > （DB CHECK ck_cm_feedback_only_assistant 的 API 面）、UPDATE…WHERE solvedStatus IS NULL 原子守卫
  > 0 行→409 FEEDBACK_LOCKED（并发双发只一个 204）、成功 204。北极星口径=solvedStatus/unsolvedReason 列
  > 直读（V7 ENUM），20-8 归档时出样例 SQL 与手工核对。ChatFeedbackTest 5 用例。
- [x] 2.5 配额与并发：10/min、100/day(UTC)、同会话 409、消息 3–2000 码点 — 验证：429 带 Retry-After；日切边界用例
  > 日配额判于 10/min 限流之后（spec 判定序）：计数源=chat_messages user 行 JOIN chat_sessions
  > （输入审拒绝不建消息→天然不计），UTC 日首比较（灰带=存服务器本地时间，部署假设 TZ=UTC，20-8 登记）；
  > 429 ASK_QUOTA_EXCEEDED+Retry-After(至 UTC 零点，钳 [1,86400])，app.ai.daily-quota 默 100 可配。
  > AskFlowTest quota 用例含日切边界（昨日 user 行挪出计数→放行）。同会话 409/3–2000 码点 1.x 已绿。
  > R8 历史端点随本项落地（3.3 前端列表页的依赖面）：GET /chat/sessions 与 /chat/sessions/{id}/messages
  > cursor 20/页（ChatCursorService=GuideCursorService 判例：HMAC+规范编码+15min+userId/流向绑定）、
  > 消息 createdAt DESC 新→旧、citations 原 JSON 直返（A-三方对照 API 半边=SSE 帧==API==DB 字符串用例绿）、
  > PATCH title 1–80 码点 200 回显。ChatHistoryTest 7 用例。全量 180/180。

## 3. 前端（Next）

- [ ] 3.1 `/ask` 对话页：BFF SSE 透传（不缓冲）、流渲染、部分失败保留已收内容 + 手动重试 — 验证：E2E 断流用例；DevTools 网络帧序无聚合
- [ ] 3.2 引用卡渲染（[1][2] 锚点 + 出处卡，来源下线态"offline"降级样式）+ `ai_citation_click` — 验证：快照测试
- [ ] 3.3 图片上传交互（压缩预检、进度、审核拒绝态）+ 会话历史列表页 — 验证：typecheck + vitest
- [ ] 3.4 反馈组件（Solved / Not-solved 原因单选锁）+ 兜底态样式（含"去社区"置灰引导） — 验证：S6 前端态矩阵

## 4. 评测与收口（不进 CI）

- [ ] 4.1 评测集：越界 50 题（编造率=0）、格式合规 30 题（≥90%）、OCR 20 图（≥90%）、多轮指代 10 组 — 验证：报告归档至本 change 目录
- [ ] 4.2 真实供应商冒烟：P95 首 token ≤3s、全答 ≤15s（30 题采样） — 验证：报告归档
- [ ] 4.3 check.sh 全绿；spec↔TS↔DTO 三方对照；北极星看板查询脚本化 — 验证：证据附 PR

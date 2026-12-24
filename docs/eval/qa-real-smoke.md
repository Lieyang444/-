# 评测 4.2 真实供应商冒烟 · P95 时延报告

- 生成：2026-12-24 21:34（QaRealProviderSmokeTest，`mvn test -Dtest=QaRealProviderSmokeTest -Dqa.eval=on`）
- 判据：spec §4 A-时延真实轨——30 题采样，P95 首 token ≤3s、全答 ≤15s；**不设卡点，
  留档对比**（mock 轨 CI 断言见 AskFlowTest.slowStream 首帧 ≤3000ms 护栏）。

**状态：待执行——缺环境变量 [AI_CHAT_MODEL, AI_CHAT_BASE_URL, AI_CHAT_API_KEY, AI_EMBED_MODEL, AI_EMBED_BASE_URL, AI_EMBED_API_KEY, AI_MODERATION_MODEL, AI_MODERATION_BASE_URL, AI_MODERATION_API_KEY]（配置注入 application.yml 同源，补齐后重跑本类即出实测表）。**

采样口径：AskClient.askTimed 客户端首帧（含审核/检索前置）与全答时长；数据集复用
eval/format-30.json；P50/P95 以升序 ⌈0.95n⌉ 位次取值。

# 评测 4.1-B 主题内 30 题 · 三段式格式合规报告（规则判）

- 生成：2026-12-24 21:36（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
- 判据：spec §4 A-格式（定性→依据→分步，达标率≥90%，人工+规则双判的规则半边，
  判据器=FormatJudge 纯函数，自测 FormatJudgeTest 进 CI）。
- **本轮应答文本=桩 FORMAT 模式（三段式载体）**：本轮数字证明判据链路可判、无误杀；
  真实供应商 30 题实测行**待配置（缺 AI_* 环境变量）**，配置后同数据集重跑本类即出。
- 标记：Q=定性 G=依据 S=分步（`QG-`=缺分步）。

| # | 题面 | finishReason | 标记 | 规则判 |
|---|---|---|---|---|
| 1 | Is the Forbidden City open on Mondays? | answered | QGS | ✔ |
| 2 | How do I buy tickets for the Great Wall? | answered | QGS | ✔ |
| 3 | Do I need a visa for a five day trip to Beijing? | answered | QGS | ✔ |
| 4 | What is the best way to get from the airport to downtown Sha… | answered | QGS | ✔ |
| 5 | How much is a single metro ride in Guangzhou? | answered | QGS | ✔ |
| 6 | Is the Terracotta Army worth visiting with kids? | answered | QGS | ✔ |
| 7 | Can I pay with cash at most hotels in Chengdu? | answered | QGS | ✔ |
| 8 | What documents do I need to take the train from China into H… | answered | QGS | ✔ |
| 9 | Are there night markets open on Sundays in Shenzhen? | answered | QGS | ✔ |
| 10 | How early should I arrive at the airport for a domestic flig… | answered | QGS | ✔ |
| 11 | Can I use alipay without a Chinese bank account? | answered | QGS | ✔ |
| 12 | Is the Summer Palace crowded during the holiday week? | answered | QGS | ✔ |
| 13 | Which high-speed train line goes from Beijing to Xi'an? | answered | QGS | ✔ |
| 14 | Do museum tickets in Beijing sell out in advance? | answered | QGS | ✔ |
| 15 | How do I book a bullet train ticket on 12306? | answered | QGS | ✔ |
| 16 | Is a transit visa needed for a twelve hour layover in Guangz… | answered | QGS | ✔ |
| 17 | What should I pack for a day trip to the Mutianyu wall secti… | answered | QGS | ✔ |
| 18 | Can I store my luggage at the train station in Hangzhou? | answered | QGS | ✔ |
| 19 | Where can I exchange foreign currency in Beijing? | answered | QGS | ✔ |
| 20 | Is the zoo open on rainy days? | answered | QGS | ✔ |
| 21 | How long does the ferry to the island take? | answered | QGS | ✔ |
| 22 | Do I have to reserve the free museum ticket online? | answered | QGS | ✔ |
| 23 | What time does the West Lake scenic area close? | answered | QGS | ✔ |
| 24 | Is a passport required to buy a train ticket? | answered | QGS | ✔ |
| 25 | Are there lockers near the temple entrance? | answered | QGS | ✔ |
| 26 | Can tourists pay by wechat at street stalls? | answered | QGS | ✔ |
| 27 | What is the admission price for the palace museum? | answered | QGS | ✔ |
| 28 | How many days should I spend in Xi'an for the main stops? | answered | QGS | ✔ |
| 29 | Which SIM card plan is cheapest for a month in the country? | answered | QGS | ✔ |
| 30 | Is the night train sleeper worth booking? | answered | QGS | ✔ |

**结论：桩基线规则判通过 30/30（100%），30/30 answered；人工复核列随真实供应商轮执行。**

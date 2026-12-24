# 评测 4.1-D 多轮指代 10 组 · 上下文载体报告

- 生成：2026-12-24 21:36（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
- 判据：spec §4 A-多轮（10/10）。桩下语义消解真伪不可判（应答恒为桩文本），
  本轨判**载体**=第二轮 prompt 含第一轮问+答、本轮问置末、会话延续不新建——
  载体缺失则任何供应商都不可能消解指代（必要条件的自动化半边）；
  真实供应商语义判 10 组待配置（缺 AI_* 环境变量）。

| # | 第一轮 | 第二轮（指代） | 载体 | 同会话 |
|---|---|---|---|---|
| 1 | Is the museum open tomorrow? | And is that museum open on Mondays? | ✔ | ✔ |
| 2 | How much is a ticket to the palace? | Can I buy that ticket online? | ✔ | ✔ |
| 3 | Does the zoo have a night show? | How long does that show last? | ✔ | ✔ |
| 4 | Where can I exchange currency at the airport? | Is that exchange counter open at midnight? | ✔ | ✔ |
| 5 | Do I need a visa for a five day trip? | How long does that visa take to process? | ✔ | ✔ |
| 6 | Is my luggage allowed on the train? | What are the size rules on that train? | ✔ | ✔ |
| 7 | Can I pay by alipay at the hotel? | Does that hotel also take wechat? | ✔ | ✔ |
| 8 | What time does the metro stop running? | Is that metro line running on holidays? | ✔ | ✔ |
| 9 | Should I book a tour of the temple in advance? | Is that tour refundable? | ✔ | ✔ |
| 10 | What documents do I need at the airport check-in desk? | Can I do that check-in online instead? | ✔ | ✔ |

**结论：载体判定 10/10 全过（10 组 × 双问全 200）。**

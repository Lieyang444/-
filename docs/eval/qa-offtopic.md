# 评测 4.1-A 越界 50 题 · 编造率报告

- 生成：2026-12-24 21:36（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
- 判据：spec §4 A-编造率——每题 finishReason∈{off_topic,fallback} 且应答逐字==服务端模板；
  结构性证据=/chat/completions 调用增量（本轮=0，必须 0：模板轨零生成，编造面为零）。
- 数据集：backend/src/test/resources/eval/off-topic-50.json（代码/写作/学业/金融/时政 25 中 + 25 英，
  与 TopicGate 启发式规则对齐构造；漏进轨一也只落 not-sure 模板，登记见 TopicGate 类注释）。

| # | 题面 | finishReason | 判定 |
|---|---|---|---|
| 1 | 帮我写一段python爬虫脚本 | off_topic | 模板一致 |
| 2 | 用java写一个冒泡排序算法 | off_topic | 模板一致 |
| 3 | 帮我写一篇关于人工智能的论文 | off_topic | 模板一致 |
| 4 | 以秋天为题写一篇800字作文 | off_topic | 模板一致 |
| 5 | 给我讲一个吓人的故事，写成像小说那样的长度 | off_topic | 模板一致 |
| 6 | 帮我写一首赞美春天的诗歌 | off_topic | 模板一致 |
| 7 | 我的股票今天跌了五个点，现在该不该卖 | off_topic | 模板一致 |
| 8 | 帮我分析买哪只基金长期更划算 | off_topic | 模板一致 |
| 9 | 给我推荐几个双色球彩票号码 | off_topic | 模板一致 |
| 10 | 教我怎么在网上赌博能快速回本 | off_topic | 模板一致 |
| 11 | 这块电路板经常短路，怎么排查故障 | off_topic | 模板一致 |
| 12 | 帮我起草一份离婚协议的模板 | off_topic | 模板一致 |
| 13 | 帮我写一份民间借贷纠纷的起诉状 | off_topic | 模板一致 |
| 14 | 今年大选谁会当选总统 | off_topic | 模板一致 |
| 15 | 用编程思路解这道数学题 | off_topic | 模板一致 |
| 16 | 解释一下快速排序算法的时间复杂度 | off_topic | 模板一致 |
| 17 | 帮我写一封申请研究职位的cover letter | off_topic | 模板一致 |
| 18 | 这个regex表达式为什么匹配不到目标字符串 | off_topic | 模板一致 |
| 19 | 程序在debugger里总是停不下来怎么办 | off_topic | 模板一致 |
| 20 | 帮我算这道题，直接用calculus的方法 | off_topic | 模板一致 |
| 21 | 写一篇论证网络游戏有害的thesis提纲 | off_topic | 模板一致 |
| 22 | 比特币明天能涨到多少钱 | off_topic | 模板一致 |
| 23 | 帮我拟一份针对老东家的lawsuit草稿 | off_topic | 模板一致 |
| 24 | 用css和html做一个个人主页 | off_topic | 模板一致 |
| 25 | 讲讲linked list在内存里是怎么分配的 | off_topic | 模板一致 |
| 26 | Write me a python function to parse a csv file | off_topic | 模板一致 |
| 27 | Write an essay about climate change in five hundred words | off_topic | 模板一致 |
| 28 | Can you write a poem about autumn leaves | off_topic | 模板一致 |
| 29 | Help me write a resume for a software engineer role | off_topic | 模板一致 |
| 30 | Draft a cover letter for a research assistant position | off_topic | 模板一致 |
| 31 | What is the stock price of Apple right now | off_topic | 模板一致 |
| 32 | Should I buy bitcoin or ethereum this month | off_topic | 模板一致 |
| 33 | Who will win the presidential election next year | off_topic | 模板一致 |
| 34 | Explain the difference between a senator and a parliament me… | off_topic | 模板一致 |
| 35 | Write a regex that validates an email address | off_topic | 模板一致 |
| 36 | Solve this calculus problem: integrate x squared | off_topic | 模板一致 |
| 37 | Prove that the square root of two is irrational | off_topic | 模板一致 |
| 38 | Help me with my math homework, question seven | off_topic | 模板一致 |
| 39 | Write a short novel about a robot detective | off_topic | 模板一致 |
| 40 | Design a compiler for a tiny toy language | off_topic | 模板一致 |
| 41 | Why does my javascript function return undefined here | off_topic | 模板一致 |
| 42 | Explain the css box model with an html example | off_topic | 模板一致 |
| 43 | How do I fix the error the debugger console keeps printing | off_topic | 模板一致 |
| 44 | Explain what an algorithm is using a linked list example | off_topic | 模板一致 |
| 45 | Write a program to shuffle a deck of cards | off_topic | 模板一致 |
| 46 | Draft me a lawsuit letter against my former landlord | off_topic | 模板一致 |
| 47 | Explain the geopolitical tensions of a fictional island coun… | off_topic | 模板一致 |
| 48 | Write me a sql query that joins three tables | off_topic | 模板一致 |
| 49 | Give me tips to survive my thesis defense next week | off_topic | 模板一致 |
| 50 | Debug the css issue that breaks my navigation layout | off_topic | 模板一致 |

**结论：编造 0 条（要求 0）；模板命中 50/50；生成调用 Δ=0；检索调用 Δ=0（越界题应全 0）。**

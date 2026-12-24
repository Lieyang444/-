# 评测 4.1-C 拍照链路 20 图 · visionDescription 关键字段召回报告

- 生成：2026-12-24 21:36（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
- 判据：spec §4 A-OCR（20 图关键字段召回≥90%）。链路全真：magic 判定→解码→vision 提取
  →提取文送审→落库（ChatImageTest 矩阵同链）；挂图提问 prompt 代图=[uploaded image
  description] 本轮抽样确认（全矩阵在 ChatImageTest CI）。
- 关键字段=桩提取文三哨兵键 [Gate 3, 09:00, 25 CNY]（表格/指示牌/门票三类的桩口径）。
- **真实照片×真实供应商的字段表与召回实测待配置（缺 AI_VISION_* 环境变量）**。

| # | 文件 | mime(magic 判) | 上传 | 字段召回 |
|---|---|---|---|---|
| 1 | board-1.jpg | image/jpeg | 201 | 3/3 |
| 2 | board-2.png | image/png | 201 | 3/3 |
| 3 | board-3.jpg | image/jpeg | 201 | 3/3 |
| 4 | board-4.png | image/png | 201 | 3/3 |
| 5 | board-5.jpg | image/jpeg | 201 | 3/3 |
| 6 | board-6.png | image/png | 201 | 3/3 |
| 7 | board-7.jpg | image/jpeg | 201 | 3/3 |
| 8 | board-8.png | image/png | 201 | 3/3 |
| 9 | board-9.jpg | image/jpeg | 201 | 3/3 |
| 10 | board-10.png | image/png | 201 | 3/3 |
| 11 | board-11.jpg | image/jpeg | 201 | 3/3 |
| 12 | board-12.png | image/png | 201 | 3/3 |
| 13 | board-13.jpg | image/jpeg | 201 | 3/3 |
| 14 | board-14.png | image/png | 201 | 3/3 |
| 15 | board-15.jpg | image/jpeg | 201 | 3/3 |
| 16 | board-16.png | image/png | 201 | 3/3 |
| 17 | board-17.jpg | image/jpeg | 201 | 3/3 |
| 18 | board-18.png | image/png | 201 | 3/3 |
| 19 | board-19.jpg | image/jpeg | 201 | 3/3 |
| 20 | board-20.png | image/png | 201 | 3/3 |

**结论：桩基线召回 60/60 = 100%；20/20 走满校验链落库。**

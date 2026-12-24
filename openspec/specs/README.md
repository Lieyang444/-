# specs/ — 系统当前行为的事实源

- 每个能力（capability）一个子目录：`<capability>/spec.md`。
- 内容只描述**已经生效的行为**（归档时由 change deltas 合入），不写愿望。
- 格式规范见 `openspec/AGENTS.md` 的 "Spec 格式"。

## 当前 capabilities

| Capability | 文件 | 最近更新 |
|---|---|---|
| auth | `auth/spec.md` | 2026-12-24（合流自 add-account-profile、add-auth-security-and-status） |
| bff-credentials | `bff-credentials/spec.md` | 2026-12-24（合流自 revise-stack-nextjs） |
| guides | `guides/spec.md` | 2026-12-24（合流自 add-attraction-guides） |
| home | `home/spec.md` | 2026-12-24（合流自 add-home-feed） |
| qa | `qa/spec.md` | 2026-12-24（合流自 add-ai-assistant） |

另：全站错误码登记表见 `error-codes.md`（architecture.md §3.4）；Auth 注册/登录/Token 验证的调用方视角 API 速查见 `../drafts/auth-api/spec.md`（已与 `auth/spec.md` R1–R9 对齐，开放问题另立 change）。

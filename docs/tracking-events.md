# 埋点事件登记（A5）

全站前端埋点统一走 `track(event, props)`（`frontend/src/lib/track.ts`）。事件名遵循 A5 命名法 `域_动作`，
**必须先在该文件的 `TRACK_EVENTS` 白名单登记**，未登记事件编译失败。本表是白名单的镜像登记，
新增/改名事件时两处一起改（白名单为事实源，本表为可读说明）。

当前 sink 为骨架实现（`console.debug`）；接入真实分析端点由后续 change 替换 `track()` 函数体，事件语义与本表保持不变。

| 事件 | 触发点 | props | 引入 change |
| --- | --- | --- | --- |
| `health_probe` | 骨架期健康探测按钮 | — | add-project-scaffold |
| `auth_register` | 注册成功 | — | add-account-profile |
| `auth_login_success` | 登录成功 | — | add-account-profile |
| `auth_login_fail` | 登录失败 | `code`（后端错误码） | add-account-profile |
| `auth_logout` | 真正登出后（失败不计数） | — | add-account-profile |
| `profile_save` | 档案 PATCH 成功 | — | add-account-profile |
| `guide_view` | 攻略详情浏览 | `slug` | add-attraction-guides |
| `card_view` | 场景卡浏览 | `cardId` | add-attraction-guides |
| `guide_filter_search` | 城市/标签筛选点击 | `city`、`tag` | add-attraction-guides |
| `home_section_view` | 首页区块进入视口（每区块一次） | `section` | add-home-feed |
| `home_cta_click` | 首页 CTA 点击（hero / 区块 / 空态） | `ctaType` 等 | add-home-feed |
| `ai_question_submit` | 提交一次 AI 提问 | `sessionId`、`hasImage` | add-ai-assistant |
| `ai_answer_shown` | 答案落定（正常 / 审核拦截） | `finishReason`、`citationCount` | add-ai-assistant |
| `ai_citation_click` | 引用卡点击 | `sourceType`、`sourceId` | add-ai-assistant |
| `ai_feedback_submit` | 答案反馈提交（一次性） | `messageId`、`solved` | add-ai-assistant |
| `ai_image_upload` | 提问图片上传成功 | `mimeType`、`sizeBytes` | add-ai-assistant |
| `ai_answer_stop` | 用户主动点「停止」中断流式生成（断流/审核不发；此时不发 `ai_answer_shown`） | `sessionId`、`charsShown` | upgrade-ai-chat-window |
| `article_publish` | 文章发布/更新成功 | — | add-articles-crud |
| `article_ai_title_request` | 「生成标题」请求被服务端确认后（200 且解析出非空 `titles`）；401/429/5xx、审核拦截、本地超 8000 码点的先行拦截都**不发** | — | add-ai-writing-and-attraction-tools |
| `article_ai_suggest_apply` | 用户点「采纳」把建议写进表单后（`title`→标题、`tags`→标签、`polish`→正文）。建议到达本身不发，忽略建议也不发 | `kind`（`title`/`tags`/`polish`） | add-ai-writing-and-attraction-tools |
| `community_waitlist_join` | `/community` waitlist 提交成功（含幂等命中） | `already_on_list`（`true`=邮箱已在名单） | add-community-placeholder |
| `post_vote` | 投票/撤票被后端确认后（`PUT` 用返回的 `value`、`DELETE` 204 记 `none`；失败回滚不计数） | `postId`、`value`（`up`/`down`/`none`） | add-post-engagement-ui |
| `post_favorite` | 收藏态变更后（后端最终态；201 首次与 200 幂等命中同记一次） | `postId`、`favorited`（`true`=已收藏，一事件两态） | add-post-engagement-ui |
| `comment_post` | 顶层评论创建成功（用后端回的 `id`） | `postId`、`commentId` | add-post-engagement-ui |
| `comment_reply` | 回复创建成功 | `postId`、`commentId`、`parentCommentId` | add-post-engagement-ui |
| `comment_delete` | 删除自己评论成功（204 之后） | `postId`、`commentId` | add-post-engagement-ui |
| `todo_create` | 待办创建成功（201 之后，用后端回的对象上行） | — | add-todo-list |
| `todo_toggle` | 完成态翻转被后端确认（200 之后；幂等无操作与 409 不计数） | `done`（`true`=已完成，一事件两态） | add-todo-list |
| `todo_delete` | 删除成功（204 之后；并发撞 404「已被删」视同达成但不计数） | — | add-todo-list |
| `spot_favorite` | 景点收藏态变更后（后端最终态；201 首次与 200 幂等命中同记一次） | `postId`（填景点 slug）、`favorited`（一事件两态） | connect-spots-to-backend |
| `spot_comment_post` | 景点顶层评论创建成功（用后端回的 `id`） | `postId`（景点 slug）、`commentId` | connect-spots-to-backend |
| `spot_comment_reply` | 景点回复创建成功 | `postId`（景点 slug）、`commentId`、`parentCommentId` | connect-spots-to-backend |
| `spot_comment_delete` | 删除自己景点评论成功（204 之后） | `postId`（景点 slug）、`commentId` | connect-spots-to-backend |

> 口径：埋点只在**服务端确认成功后**触发，失败态不计（`auth_login_fail` 是唯一例外，用于观测登录失败码分布）。
> `community_waitlist_join` 用 `already_on_list` 区分「新入表」与「重复提交」，因此本事件只统计意图、不统计行数增量。
> AI 写作侧的漏斗只到「标题请求 → 采纳」：登记名里只有 `title` 有请求事件，`tags`/`polish` 仅在采纳侧计数，
> 故这两个事件可读采纳率，不可读三 kinds 的请求量对比。

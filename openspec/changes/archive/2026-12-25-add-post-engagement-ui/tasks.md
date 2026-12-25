# Tasks: add-post-engagement-ui

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 前端门禁只有 `npm run typecheck` + `npm run test`（vitest/node 环境，无 DOM）：
> 逻辑全部收进 `src/lib/engagement.ts` 纯函数（design D2），JSX 层以活体取证验证。

## 1. 依赖与纯函数层

- [x] 1.1 `frontend`：`npm i lucide-react` 并确认 `Bookmark`/`BookmarkCheck`/`ThumbsUp`/`ThumbsDown`
      四个导出存在（`node -e "require(...)"` 或 d.ts 检索） — 验证：`npm ls lucide-react` + 四个图标名可在类型声明中检索到
- [x] 1.2 先写红测试 `frontend/tests/engagement.test.ts`：投票 reducer 四态
      （首次投/同侧撤票/赞↔踩互斥切换/服务端 `value` 收敛）、计数钳在 0、回滚等于原对象；
      收藏 toggle 与回滚；评论分页 `appendPage` 去重与 `hasMore = loaded < total`、
      `removeComment`；`engagementErrorKey(code)` 与 `VALIDATION_FAILED` 按 `fieldErrors[].field` 分流；
      路径构造 `votePath/favoritePath/engagementPath/commentsPath/repliesPath/commentPath`
      —— 验证：`npm run test -- engagement` 红（模块不存在）
- [x] 1.3 实现 `frontend/src/lib/engagement.ts`（类型 + 路径 + 纯 reducer + `apiFetch` 封装的
      读写函数，封套拆解复用 `posts.ts` 的 `parseResponse`） — 验证：1.2 转绿
- [x] 1.4 `frontend/src/lib/copy/{en,zh}.ts` 成对新增参与面键（按钮标签、`aria` 标签、
      各错误文案、"加载更多"/"查看 N 条回复"/"登录后参与讨论"） — 验证：`npm run test -- copy`
      （既有用例断言 en/zh 键集严格相等）

## 2. BFF 登记

- [x] 2.1 先写红测试 `frontend/tests/engagement-bff.test.ts`：六条路由的**登记参数**
      （缺 `x-bff-client` → 403 不触达上游；游客 `engagement/vote/favorite/comments POST/comments DELETE`
      → 401 不打后端；`comments`/`replies` 的 GET 游客可达；`[id]` 段 `encodeURIComponent` 后
      上游 URL 逐字符断言；PUT/DELETE/POST 方法原样转发；204 空体透传；`Retry-After` 穿透）
      —— 验证：`npm run test -- engagement-bff` 红
- [x] 2.2 建 `posts/[id]/{vote,favorite,engagement,comments}/route.ts` 四条 — 验证：2.1 对应四组转绿
- [x] 2.3 建 `comments/[id]/route.ts` 与 `comments/[id]/replies/route.ts` — 验证：2.1 全绿
- [x] 2.4 `npx next build` 通过（新增动态段与既有 `admin/[...path]` 等路由无冲突） — 验证：build 零报错

## 3. 组件与页面

- [x] 3.1 [no-test] `components/VoteButtons.tsx`：`👍 upCount | 👎 downCount`、已投侧
      `aria-pressed` 高亮、请求期 `disabled`、乐观更新走 1.3 的 reducer、失败回滚 + D8 文案、
      游客点击走 D7 深链 — 验证：typecheck + 3.4 活体
- [x] 3.2 [no-test] `components/BookmarkButton.tsx`：`Bookmark`/`BookmarkCheck` 切换、
      乐观更新与回滚、游客深链 — 验证：同上
- [x] 3.3 [no-test] `components/CommentSection.tsx` + `components/CommentForm.tsx`：顶层分页
      （"加载更多"）、回复按需展开、发布/回复（服务端回单条后追加）、作者删除（D9 判据）、
      游客态一句话引导 — 验证：同上
- [x] 3.4 改 `app/posts/[id]/page.tsx`：`PostDto` 补 `commentCount/upCount/downCount` 三键并传给
      两个按钮（初值）+ 挂载 `CommentSection`；`post.replies` 静态计数与 `commentCount` 的口径差异
      在页面注释里说清（前者是 V6 种子列，后者是实时聚合） — 验证：`curl` 详情响应键集与页面渲染一致
- [x] 3.5 `track()` 埋点按 D10 落进三处成功回调 — 验证：活体控制台可见事件名与 props

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿
- [x] 9.2 按 `skills/requesting-code-review/` 自看一遍 diff（含"游客绝不打写面""message 不进渲染"
      两条红线）
- [x] 9.3 埋点登记：`docs/tracking-events.md` 增 5 行（事件/触发点/props/本 change-id）；
      `harness/env.md` 若前端依赖清单有登记位则回填 `lucide-react` — 验证：表格与本 change 一致
- [x] 9.4 活体取证（**起服务前征询用户**）：dev 库起服务，浏览器实测
      登录→投 up→切 down（一行）→撤票→收藏 201/200→取消→发评论→回复→加载更多→
      删自己评论→游客点按钮跳 `/login?next=…`；断网/停后端制造失败验证**回滚确实生效**；
      截图或 curl 输出留档 — 验证：逐条观察点有证据
- [x] 9.5 归档：deltas 合入 `openspec/specs/community/spec.md`（ADDED R11、MODIFIED R3），
      目录移入 `changes/archive/2026-12-25-add-post-engagement-ui/`，同步
      `changes/README.md` 与 `specs/README.md` 索引 — 验证：`sh scripts/check.sh` 复绿 +
      全仓无残留 `changes/add-post-engagement-ui` 引用

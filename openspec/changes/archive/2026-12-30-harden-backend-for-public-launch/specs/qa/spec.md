# Delta: qa

## MODIFIED Requirements

### R5 拍照理解（两阶段：先上传后提问）

- **S5.1 上传**：`POST /api/v1/chat/images`（multipart，字段 `file`）→ 201
  `{imageId, visionDescription}`。仅 `image/jpeg|image/png`；≤10MB；**声明维度**任一边 ≤10,000 像素且
  总像素 ≤40,000,000（头部判定先于全量解码，防解压炸弹，判据见 security-hardening R7）。
  超限（字节或维度）→ 413 `IMAGE_TOO_LARGE`；mime 不符/解码失败 → 400 `INVALID_IMAGE`
  （以 magic bytes 复核，不信任客户端 Content-Type）。
- **S5.2 归属与 TTL**：`imageId` 非本人 → 404 `IMAGE_NOT_FOUND`；行保留 30 天（`expiresAt` 计算 SHALL 按
  UTC 口径，SHALL NOT 依赖 JVM 默认时区）后由定时任务清理
  **BLOB 与 `visionDescription`**：无 `chat_messages` 引用的过期行整行删除；仍被历史消息引用的过期行
  因 `fk_cm_image` RESTRICT 保留壳行（`id`/`userId`/`mime`/`sizeBytes`/`expiresAt`），但 `body` 置空 LONGBLOB、
  `visionDescription` 置空串（载荷同删，消息域零泄漏）。过期后 ask 引用 → 404 `IMAGE_NOT_FOUND`（与不存在/他人同码）。
- **S5.3 vision 提取**：上传即调 vision 模型产出 `visionDescription`（开签时刻表格/指示牌等文本）；
  失败 → 502 `{code:"LLM_UNAVAILABLE"}`，**整次上传失败不落库**（无半状态：要么有可用
  description，要么无 imageId）。重试 = 重新上传。
- **S5.4 ask 引用**：`imageId` 传入时该轮 user 消息在 prompt 中以 `visionDescription` 代替
  （计入 R2 窗口 10 条）；图片本身审核在**上传时**完成（S7.1），ask 时不重复审。

"use client";
// 图片上传交互（qa tasks 3.3）：预检决策在 lib/chat.planUpload（纯函数直测），
// 这里执行 canvas 降边降质 + 阶段式进度（compress→upload→analyze 由服务端同请求内 vision 决定）。
// 审核拒绝态：MODERATION_REJECTED 显示本地文案（A1：只认 code）。埋点 ai_image_upload（实际出网体积）。
import { useRef, useState } from "react";
import { ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { MAX_IMAGE_BYTES, planUpload, uploadImage, type UploadResult } from "../lib/chat";
import { errCopyKey } from "../lib/session";
import { track } from "../lib/track";

interface Props {
  disabled?: boolean;
  onAttached: (r: UploadResult) => void;
  onDetached: () => void;
}

type Stage = "idle" | "compressing" | "uploading";

export function ImageUpload({ disabled, onAttached, onDetached }: Props) {
  const [locale] = useState(detectLocale);
  const inputRef = useRef<HTMLInputElement>(null);
  const [stage, setStage] = useState<Stage>("idle");
  const [analyzing, setAnalyzing] = useState(false);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [attached, setAttached] = useState<UploadResult | null>(null);

  const tt = (key: CopyKey) => t(key, undefined, locale);
  const busy = stage !== "idle";

  async function handle(file: File) {
    setErrorKey(null);
    const plan = planUpload(file);
    if (plan.action === "reject") {
      setErrorKey(plan.copyKey);
      return;
    }
    let blob: Blob = file;
    if (plan.action === "compress") {
      setStage("compressing");
      blob = (await compressImage(file, plan.maxEdge, plan.quality)) ?? file;
      if (blob.size > MAX_IMAGE_BYTES) {
        setErrorKey("auth.err.IMAGE_TOO_LARGE"); // 压缩后仍超限（异常尺寸）：不打网络
        setStage("idle");
        return;
      }
    }
    setStage("uploading");
    const analyzeTimer = setTimeout(() => setAnalyzing(true), 2500);
    track("ai_image_upload", { mimeType: blob.type, sizeBytes: blob.size });
    try {
      const r = await uploadImage(blob, file.name || "photo.jpg");
      setAttached(r);
      onAttached(r);
    } catch (e) {
      setErrorKey(
        e instanceof ApiError && e.code === "MODERATION_REJECTED"
          ? "ask.image.rejected"
          : e instanceof ApiError
            ? errCopyKey(e.code)
            : "auth.err.generic",
      );
    } finally {
      clearTimeout(analyzeTimer);
      setAnalyzing(false);
      setStage("idle");
    }
  }

  if (attached) {
    return (
      <div style={{ fontSize: 13 }}>
        <span role="status">{tt("ask.image.attached")}</span>{" "}
        <button
          type="button"
          disabled={disabled}
          onClick={() => {
            setAttached(null);
            onDetached();
          }}
        >
          {tt("ask.image.remove")}
        </button>
      </div>
    );
  }

  return (
    <div style={{ fontSize: 13 }}>
      <input
        ref={inputRef}
        type="file"
        accept="image/png,image/jpeg"
        hidden
        onChange={(ev) => {
          const f = ev.target.files?.[0];
          ev.target.value = "";
          if (f) void handle(f);
        }}
      />
      <button type="button" disabled={disabled || busy} onClick={() => inputRef.current?.click()}>
        {tt("ask.image.attach")}
      </button>
      {stage === "compressing" ? <span style={{ marginLeft: 8 }}>{tt("ask.image.compressing")}</span> : null}
      {stage === "uploading" ? (
        <span style={{ marginLeft: 8 }}>{tt(analyzing ? "ask.image.analyzing" : "ask.image.uploading")}</span>
      ) : null}
      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", margin: "4px 0 0" }}>
          {tt(errorKey)}
        </p>
      ) : null}
    </div>
  );
}

/** 降边+重编码；解不出图/无 canvas 环境 → null（透传原文件，后端 magic/probe 兜底）。 */
async function compressImage(file: File, maxEdge: number, quality: number): Promise<Blob | null> {
  try {
    const bmp = await createImageBitmap(file);
    const scale = Math.min(1, maxEdge / Math.max(bmp.width, bmp.height));
    const w = Math.max(1, Math.round(bmp.width * scale));
    const h = Math.max(1, Math.round(bmp.height * scale));
    const canvas = document.createElement("canvas");
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext("2d");
    if (!ctx) return null;
    ctx.fillStyle = "#ffffff"; // JPEG 无 alpha：白底压平，防透明 PNG 变黑
    ctx.fillRect(0, 0, w, h);
    ctx.drawImage(bmp, 0, 0, w, h);
    return await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, "image/jpeg", quality));
  } catch {
    return null;
  }
}

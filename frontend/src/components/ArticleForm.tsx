"use client";
// 发布表单（spec：需登录）：守卫照 ProfileForm——at/rt Cookie 只覆盖 /api/bff*，页面路由上
// 服务端看不到会话，登录判定只能在客户端 fetchMe；未登录带 next 回跳送登录页。
// 提交 = createArticle：后端 POST 默认 draft，这里显式 status=published——
// 否则刚"发布"的文章停在 draft，公开列表（仅 published）永远看不到它。
import { useEffect, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { articlePath, createArticle, safeCoverUrl, splitTags } from "../lib/posts";
import { errCopyKey, fetchMe } from "../lib/session";
import { track } from "../lib/track";
import { MarkdownEditor } from "./MarkdownEditor";

export function ArticleForm() {
  const router = useRouter();
  const [locale] = useState(detectLocale);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [title, setTitle] = useState("");
  const [content, setContent] = useState("");
  const [cover, setCover] = useState("");
  const [tags, setTags] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const me = await fetchMe();
        if (!alive) return;
        if (!me) {
          setSignedIn(false);
          router.replace("/login?next=/articles/create");
          return;
        }
        setSignedIn(true);
      } catch {
        // 非 401（上游抖动）不跳转：停在 needAuth 文案，别把一次网络故障变成登出。
        if (alive) setSignedIn(false);
      }
    })();
    return () => {
      alive = false;
    };
  }, [router]);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const dto = await createArticle({
        title: title.trim(),
        content,
        coverImage: safeCoverUrl(cover.trim()),
        tags: splitTags(tags),
        status: "published",
      });
      track("article_publish");
      router.push(articlePath(dto.id));
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorKey(errCopyKey(err.code)); // A1：只认 code→key，永不解析 message
        if (err.status === 401) setSignedIn(false);
      } else {
        setErrorKey("auth.err.generic");
      }
      setBusy(false);
    }
  }

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return (
      <main>
        <h1>{tt("article.createTitle")}</h1>
        <p>{tt("article.needAuth")}</p>
      </main>
    );
  }
  return (
    <main>
      <h1>{tt("article.createTitle")}</h1>
      <form onSubmit={submit} style={{ display: "grid", gap: 10, maxWidth: 640 }}>
        <label htmlFor="ar-title">{tt("article.field.title")}</label>
        <input
          id="ar-title"
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          maxLength={200}
          required
        />
        <label htmlFor="ar-cover">{tt("article.field.cover")}</label>
        <input id="ar-cover" type="url" value={cover} onChange={(e) => setCover(e.target.value)} />
        <label htmlFor="ar-tags">{tt("article.field.tags")}</label>
        <input id="ar-tags" value={tags} onChange={(e) => setTags(e.target.value)} />
        <label htmlFor="ar-content">{tt("article.field.content")}</label>
        <MarkdownEditor id="ar-content" value={content} onChange={setContent} />
        {errorKey ? (
          <p role="alert" style={{ color: "#b3261e" }}>
            {tt(errorKey)}
          </p>
        ) : null}
        <button type="submit" disabled={busy || !title.trim() || !content.trim()}>
          {tt(busy ? "article.publishing" : "article.publish")}
        </button>
      </form>
    </main>
  );
}

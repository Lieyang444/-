"use client";
// add-user-module 7.1：个人中心「个人资料」表单（与行程档案并存），A1 locale 首帧 FALLBACK→挂载升级。
import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, FALLBACK, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";
import {
  BFF_PATHS, fieldErrorCopyKey, INTEREST_TAGS, MAX_AVATAR_URL, MAX_BIO,
  MAX_NICKNAME, MAX_INTEREST_TAGS, publicProfileFieldErrors, type PublicProfile,
  type PublicProfileField,
} from "../lib/userModule";
import styles from "./UserModule.module.css";

/** 四种事实各说各话：加载中 / 未登录 / 加载不出来 / 就绪（polish-profile-page-ux 2.2）。 */
type Phase = "loading" | "anonymous" | "unavailable" | "ready";

export function PublicProfileForm() {
  const router = useRouter();
  const [locale, setLocale] = useState(FALLBACK);
  const [phase, setPhase] = useState<Phase>("loading");
  const [reloadKey, setReloadKey] = useState(0);
  const [nickname, setNickname] = useState("");
  const [avatarUrl, setAvatarUrl] = useState("");
  const [bio, setBio] = useState("");
  const [tags, setTags] = useState<string[]>([]);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [fieldKeys, setFieldKeys] = useState<Partial<Record<PublicProfileField, CopyKey>>>({});
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    setLocale(detectLocale());
  }, []);

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const me = await fetchMe();
        if (!alive) return;
        if (!me) {
          setPhase("anonymous");
          router.replace("/login?next=/profile");
          return;
        }
        const p = await apiFetch<PublicProfile>(BFF_PATHS.profile);
        if (!alive) return;
        applyProfile(p);
        setPhase("ready");
      } catch (err) {
        if (!alive) return;
        // 只有 401 才是"没登录"；其余是"加载不出来"，用 profilePublic.unavailable + 重试，别去教用户登录
        setPhase(err instanceof ApiError && err.status === 401 ? "anonymous" : "unavailable");
      }
    })();
    return () => { alive = false; };
  }, [router, reloadKey]);

  function applyProfile(p: PublicProfile) {
    setNickname(p.nickname ?? "");
    setAvatarUrl(p.avatarUrl ?? "");
    setBio(p.bio ?? "");
    setTags(p.interestTags ?? []);
  }

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);
  const describedBy = (...ids: (string | undefined)[]) => {
    const joined = ids.filter(Boolean).join(" ");
    return joined === "" ? undefined : joined;
  };
  const fieldError = (id: string, copyKey: CopyKey | undefined) =>
    copyKey ? (
      <p id={id} className={styles.alert} role="alert">
        {tt(copyKey)}
      </p>
    ) : null;

  function toggleTag(slug: string) {
    setTags((current) => current.includes(slug)
      ? current.filter((item) => item !== slug)
      : current.length < MAX_INTEREST_TAGS ? [...current, slug].sort() : current);
  }

  async function save(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setFieldKeys({});
    setErrorKey(null);
    setSaved(false);
    // 本地能判定的失败不发请求，但每个失败字段都要被标出来（"请检查标出的字段"得先有标出的字段）
    const localErrors = publicProfileFieldErrors({ nickname, avatarUrl, bio, interestTags: tags });
    if (Object.keys(localErrors).length > 0) {
      setFieldKeys(localErrors);
      setErrorKey("auth.err.VALIDATION_FAILED");
      return;
    }
    setBusy(true);
    try {
      const updated = await apiFetch<PublicProfile>(BFF_PATHS.profile, {
        method: "PATCH",
        body: JSON.stringify({
          nickname: nickname.trim() || null,
          avatarUrl: avatarUrl.trim() || null,
          bio: bio.trim() || null,
          interestTags: tags,
        }),
      });
      applyProfile(updated);
      setSaved(true);
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 401) {
          setPhase("anonymous");
          return;
        }
        const marks: Partial<Record<PublicProfileField, CopyKey>> = {};
        for (const fe of err.fieldErrors ?? []) marks[fe.field as PublicProfileField] = fieldErrorCopyKey(fe.code);
        if (Object.keys(marks).length > 0) {
          setFieldKeys(marks);
          setErrorKey("auth.err.VALIDATION_FAILED");
        } else {
          setErrorKey(errCopyKey(err.code));
        }
      } else {
        setErrorKey("auth.err.generic");
      }
    } finally {
      setBusy(false);
    }
  }

  if (phase === "loading") {
    return (
      <section className={styles.section} aria-labelledby="pp-title">
        <h2 className={styles.title} id="pp-title">{tt("profilePublic.title")}</h2>
        <p className={styles.muted} role="status">…</p>
      </section>
    );
  }

  if (phase === "anonymous") {
    return (
      <section className={styles.section} aria-labelledby="pp-title">
        <h2 className={styles.title} id="pp-title">{tt("profilePublic.title")}</h2>
        <p className={styles.subtitle}>{tt("profilePublic.signInRequired")}</p>
        <Link className={styles.buttonGhost} href="/login?next=/profile">{tt("auth.signIn")}</Link>
      </section>
    );
  }

  if (phase === "unavailable") {
    return (
      <section className={styles.section} aria-labelledby="pp-title">
        <h2 className={styles.title} id="pp-title">{tt("profilePublic.title")}</h2>
        <p className={styles.alert} role="alert">{tt("profilePublic.unavailable")}</p>
        <button type="button" className={styles.button} onClick={() => setReloadKey((k) => k + 1)}>
          {tt("form.retry")}
        </button>
      </section>
    );
  }

  return (
    <section className={styles.section} aria-labelledby="pp-title">
      <p className={styles.eyebrow}>{tt("profilePublic.eyebrow")}</p>
      <h2 className={styles.title} id="pp-title">{tt("profilePublic.title")}</h2>
      <p className={styles.subtitle}>{tt("profilePublic.subtitle")}</p>
      <form onSubmit={save} className={styles.grid}>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pp-nickname">{tt("profilePublic.nickname")}</label>
          <input id="pp-nickname" className={styles.input} value={nickname} maxLength={MAX_NICKNAME}
            aria-invalid={fieldKeys.nickname ? true : undefined}
            aria-describedby={describedBy("pp-nickname-err")}
            onChange={(ev) => setNickname(ev.target.value)} />
          {fieldError("pp-nickname-err", fieldKeys.nickname)}
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pp-avatar">{tt("profilePublic.avatarUrl")}</label>
          <div style={{ display: "flex", alignItems: "center", gap: "0.75rem" }}>
            {avatarUrl.startsWith("https://")
              ? <img className={styles.avatar} src={avatarUrl} alt={tt("profilePublic.avatarAlt")} />
              : <span className={styles.avatarFallback}>{nickname.trim().slice(0, 1) || "?"}</span>}
            <input id="pp-avatar" className={styles.input} value={avatarUrl} maxLength={MAX_AVATAR_URL}
              aria-invalid={fieldKeys.avatarUrl ? true : undefined}
              aria-describedby={describedBy("pp-avatar-err")}
              onChange={(ev) => setAvatarUrl(ev.target.value)} />
          </div>
          {fieldError("pp-avatar-err", fieldKeys.avatarUrl)}
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pp-bio">{tt("profilePublic.bio")}</label>
          <textarea id="pp-bio" className={styles.textarea} value={bio} maxLength={MAX_BIO}
            aria-invalid={fieldKeys.bio ? true : undefined}
            aria-describedby={describedBy("pp-bio-err")}
            onChange={(ev) => setBio(ev.target.value)} />
          {fieldError("pp-bio-err", fieldKeys.bio)}
        </div>
        <div className={styles.row}>
          <span className={styles.label}>{tt("profilePublic.interestTags")} · {tt("profilePublic.tagLimit")}</span>
          <div className={styles.tags}>
            {INTEREST_TAGS.map((slug) => {
              const active = tags.includes(slug);
              return (
                <label key={slug} className={`${styles.tag} ${active ? styles.tagActive : ""}`}>
                  <input type="checkbox" checked={active} onChange={() => toggleTag(slug)} />
                  {tt(`spot.tag.${slug}` as CopyKey)}
                </label>
              );
            })}
          </div>
          {fieldError("pp-tags-err", fieldKeys.interestTags)}
        </div>
        {errorKey ? <p role="alert" className={styles.alert}>{tt(errorKey)}</p> : null}
        {saved ? <p role="status" className={styles.status}>{tt("profilePublic.saved")}</p> : null}
        <button type="submit" className={styles.button} disabled={busy}>{tt("profilePublic.save")}</button>
      </form>
    </section>
  );
}

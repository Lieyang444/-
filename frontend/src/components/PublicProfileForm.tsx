"use client";
// add-user-module 7.1：个人中心「个人资料」表单（与行程档案并存），A1 locale 首帧 FALLBACK→挂载升级。
import { useEffect, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, FALLBACK, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";
import {
  BFF_PATHS, INTEREST_TAGS, isValidAvatarUrl, isValidBio, isValidNickname,
  MAX_INTEREST_TAGS, type PublicProfile,
} from "../lib/userModule";
import styles from "./UserModule.module.css";

export function PublicProfileForm() {
  const router = useRouter();
  const [locale, setLocale] = useState(FALLBACK);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [nickname, setNickname] = useState("");
  const [avatarUrl, setAvatarUrl] = useState("");
  const [bio, setBio] = useState("");
  const [tags, setTags] = useState<string[]>([]);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    setLocale(detectLocale());
    let alive = true;
    (async () => {
      try {
        const me = await fetchMe();
        if (!alive) return;
        if (!me) {
          setSignedIn(false);
          router.replace("/login?next=/profile");
          return;
        }
        setSignedIn(true);
        const p = await apiFetch<PublicProfile>(BFF_PATHS.profile);
        if (!alive) return;
        setNickname(p.nickname ?? "");
        setAvatarUrl(p.avatarUrl ?? "");
        setBio(p.bio ?? "");
        setTags(p.interestTags ?? []);
      } catch {
        if (alive) setSignedIn(false);
      }
    })();
    return () => { alive = false; };
  }, [router]);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  function toggleTag(slug: string) {
    setTags((current) => current.includes(slug)
      ? current.filter((item) => item !== slug)
      : current.length < MAX_INTEREST_TAGS ? [...current, slug].sort() : current);
  }

  async function save(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    if (!isValidNickname(nickname) || !isValidAvatarUrl(avatarUrl.trim()) || !isValidBio(bio)) {
      setErrorKey("auth.err.VALIDATION_FAILED");
      return;
    }
    setBusy(true);
    setErrorKey(null);
    setSaved(false);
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
      setNickname(updated.nickname ?? "");
      setAvatarUrl(updated.avatarUrl ?? "");
      setBio(updated.bio ?? "");
      setTags(updated.interestTags ?? []);
      setSaved(true);
    } catch (err) {
      setErrorKey(err instanceof ApiError ? errCopyKey(err.code) : "auth.err.generic");
      if (err instanceof ApiError && err.status === 401) setSignedIn(false);
    } finally {
      setBusy(false);
    }
  }

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return <section className={styles.section}><p>{tt("profilePublic.signInRequired")}</p></section>;
  }

  return (
    <section className={styles.section}>
      <p className={styles.eyebrow}>{tt("profilePublic.eyebrow")}</p>
      <h2 className={styles.title}>{tt("profilePublic.title")}</h2>
      <p className={styles.subtitle}>{tt("profilePublic.subtitle")}</p>
      <form onSubmit={save} className={styles.grid}>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pp-nickname">{tt("profilePublic.nickname")}</label>
          <input id="pp-nickname" className={styles.input} value={nickname}
            onChange={(ev) => setNickname(ev.target.value)} />
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pp-avatar">{tt("profilePublic.avatarUrl")}</label>
          <div style={{ display: "flex", alignItems: "center", gap: "0.75rem" }}>
            {avatarUrl.startsWith("https://")
              ? <img className={styles.avatar} src={avatarUrl} alt={tt("profilePublic.avatarAlt")} />
              : <span className={styles.avatarFallback}>{nickname.trim().slice(0, 1) || "?"}</span>}
            <input id="pp-avatar" className={styles.input} value={avatarUrl}
              onChange={(ev) => setAvatarUrl(ev.target.value)} />
          </div>
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pp-bio">{tt("profilePublic.bio")}</label>
          <textarea id="pp-bio" className={styles.textarea} value={bio}
            onChange={(ev) => setBio(ev.target.value)} />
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
        </div>
        {errorKey ? <p role="alert" className={styles.alert}>{tt(errorKey)}</p> : null}
        {saved ? <p role="status" className={styles.status}>{tt("profilePublic.saved")}</p> : null}
        <button type="submit" className={styles.button} disabled={busy}>{tt("profilePublic.save")}</button>
      </form>
    </section>
  );
}

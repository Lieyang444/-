"use client";
// 行程档案表单（tasks 3.3；契约见 specs/auth R6 S6）。空选择 = 不触碰该列（显式 null/缺 key 均为 no-op），
// 四列无"清空"产品语义（MVP 声明，见 TripProfileService 注释）→ 已有值的下拉把占位项置 disabled，
// 不给用户一个点了什么也不会发生的"清空"（polish-profile-page-ux 3.1）。
import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { apiFetch, ApiError } from "../lib/api";
import { FALLBACK, detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";
import { fieldErrorCopyKey } from "../lib/userModule";
import { track } from "../lib/track";
import styles from "./UserModule.module.css";

const CITIES = ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"] as const;
const DOC_TYPES = ["passport", "travelDocument", "other"] as const;
const PAYMENTS = ["none", "alipay", "wechat", "both"] as const;

interface Profile {
  exists: boolean;
  cityCode: string | null;
  entryDate: string | null;
  docType: string | null;
  paymentSetupStatus: string | null;
}

/** 四种事实各说各话：加载中 / 未登录 / 加载不出来 / 就绪（polish-profile-page-ux 2.1）。 */
type Phase = "loading" | "anonymous" | "unavailable" | "ready";
type TripField = "cityCode" | "entryDate" | "docType" | "paymentSetupStatus";

export function ProfileForm() {
  const router = useRouter();
  // A1 水合纪律：SSR 与客户端首帧一律 FALLBACK，挂载后才升级（detectLocale 直取会让 zh 浏览器整棵重建子树）
  const [locale, setLocale] = useState(FALLBACK);
  const [phase, setPhase] = useState<Phase>("loading");
  const [reloadKey, setReloadKey] = useState(0);
  const [cityCode, setCityCode] = useState("");
  const [entryDate, setEntryDate] = useState("");
  const [docType, setDocType] = useState("");
  const [payment, setPayment] = useState("");
  // 已有值的列：占位空选项禁用（值来自服务端，改本地输入不影响它）
  const [filled, setFilled] = useState({ cityCode: false, docType: false, payment: false });
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [fieldKeys, setFieldKeys] = useState<Partial<Record<TripField, CopyKey>>>({});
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
          // 未登录：/profile 不该停在空壳上，带回跳上下文送去登录页（S10.3）。
          // 判定只能在客户端：at/rt 的 Cookie Path 只覆盖 /api/bff*，页面路由上服务端看不到会话。
          setPhase("anonymous");
          router.replace("/login?next=/profile");
          return;
        }
        const p = await apiFetch<Profile>("/users/me/trip-profile");
        if (!alive) return;
        applyProfile(p);
        setPhase("ready");
      } catch (err) {
        if (!alive) return;
        // 只有 401 才是"没登录"；上游 5xx / 网络抖动说"暂时加载不出来"并可重试，别把故障报成登出。
        setPhase(err instanceof ApiError && err.status === 401 ? "anonymous" : "unavailable");
      }
    })();
    return () => {
      alive = false;
    };
    // reloadKey：unavailable 态的"重试"入口 +1，重跑整段加载
  }, [router, reloadKey]);

  function applyProfile(p: Profile) {
    setCityCode(p.cityCode ?? "");
    setEntryDate(p.entryDate ?? "");
    setDocType(p.docType ?? "");
    setPayment(p.paymentSetupStatus ?? "");
    setFilled({ cityCode: p.cityCode != null, docType: p.docType != null, payment: p.paymentSetupStatus != null });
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

  async function save(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    setFieldKeys({});
    setSaved(false);
    try {
      const updated = await apiFetch<Profile>("/users/me/trip-profile", {
        method: "PATCH",
        body: JSON.stringify({
          cityCode: cityCode || null,
          entryDate: entryDate || null,
          docType: docType || null,
          paymentSetupStatus: payment || null,
        }),
      });
      applyProfile(updated); // 回读服务端事实，不在界面上装作"清空成功了"
      track("profile_save");
      setSaved(true);
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 401) {
          setPhase("anonymous");
          return;
        }
        // A1：字段级 code 优先（如 CITY_UNKNOWN），其余按字段挂"请检查该字段"；顶层码兜底，永不解析 message
        const marks: Partial<Record<TripField, CopyKey>> = {};
        for (const fe of err.fieldErrors ?? []) marks[fe.field as TripField] = fieldErrorCopyKey(fe.code);
        if (Object.keys(marks).length > 0) {
          setFieldKeys(marks);
          setErrorKey("auth.err.VALIDATION_FAILED"); // 此刻确有字段被标出，那句"请检查标出的字段"才是真话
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
      <section className={styles.section} aria-labelledby="pf-title">
        <h1 className={styles.title} id="pf-title">{tt("profile.title")}</h1>
        <p className={styles.muted} role="status">…</p>
      </section>
    );
  }

  if (phase === "anonymous") {
    return (
      <section className={styles.section} aria-labelledby="pf-title">
        <h1 className={styles.title} id="pf-title">{tt("profile.title")}</h1>
        <p className={styles.subtitle}>{tt("profile.needAuth")}</p>
        <Link className={styles.buttonGhost} href="/login?next=/profile">{tt("auth.signIn")}</Link>
      </section>
    );
  }

  if (phase === "unavailable") {
    return (
      <section className={styles.section} aria-labelledby="pf-title">
        <h1 className={styles.title} id="pf-title">{tt("profile.title")}</h1>
        <p className={styles.alert} role="alert">{tt("profile.unavailable")}</p>
        <button type="button" className={styles.button} onClick={() => setReloadKey((k) => k + 1)}>
          {tt("form.retry")}
        </button>
      </section>
    );
  }

  return (
    <section className={styles.section} aria-labelledby="pf-title">
      <h1 className={styles.title} id="pf-title">{tt("profile.title")}</h1>
      <p className={styles.subtitle}>{tt("profile.subtitle")}</p>
      <form onSubmit={save} className={styles.grid}>
        <p className={styles.hint}>{tt("profile.noClearHint")}</p>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pf-city">{tt("profile.cityCode")}</label>
          <select
            id="pf-city"
            className={styles.select}
            value={cityCode}
            aria-invalid={fieldKeys.cityCode ? true : undefined}
            aria-describedby={describedBy("pf-city-err")}
            onChange={(ev) => setCityCode(ev.target.value)}
          >
            <option value="" disabled={filled.cityCode}>—</option>
            {CITIES.map((c) => <option key={c} value={c}>{tt(`city.${c}` as CopyKey)}</option>)}
          </select>
          {fieldError("pf-city-err", fieldKeys.cityCode)}
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pf-date">{tt("profile.entryDate")}</label>
          <input
            id="pf-date"
            className={styles.input}
            type="date"
            value={entryDate}
            aria-invalid={fieldKeys.entryDate ? true : undefined}
            aria-describedby={describedBy("pf-date-hint", "pf-date-err")}
            onChange={(ev) => setEntryDate(ev.target.value)}
          />
          <p className={styles.hint} id="pf-date-hint">{tt("profile.entryDateHint")}</p>
          {fieldError("pf-date-err", fieldKeys.entryDate)}
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pf-doc">{tt("profile.docType")}</label>
          <select
            id="pf-doc"
            className={styles.select}
            value={docType}
            aria-invalid={fieldKeys.docType ? true : undefined}
            aria-describedby={describedBy("pf-doc-err")}
            onChange={(ev) => setDocType(ev.target.value)}
          >
            <option value="" disabled={filled.docType}>—</option>
            {DOC_TYPES.map((d) => <option key={d} value={d}>{tt(`profile.docType.${d}` as CopyKey)}</option>)}
          </select>
          {fieldError("pf-doc-err", fieldKeys.docType)}
        </div>
        <div className={styles.row}>
          <label className={styles.label} htmlFor="pf-pay">{tt("profile.paymentSetupStatus")}</label>
          <select
            id="pf-pay"
            className={styles.select}
            value={payment}
            aria-invalid={fieldKeys.paymentSetupStatus ? true : undefined}
            aria-describedby={describedBy("pf-pay-err")}
            onChange={(ev) => setPayment(ev.target.value)}
          >
            <option value="" disabled={filled.payment}>—</option>
            {PAYMENTS.map((p) => <option key={p} value={p}>{tt(`profile.payment.${p}` as CopyKey)}</option>)}
          </select>
          {fieldError("pf-pay-err", fieldKeys.paymentSetupStatus)}
        </div>
        {errorKey ? <p role="alert" className={styles.alert}>{tt(errorKey)}</p> : null}
        {saved ? <p role="status" className={styles.status}>{tt("profile.saved")}</p> : null}
        <button type="submit" className={styles.button} disabled={busy}>
          {tt(busy ? "profile.saving" : "profile.save")}
        </button>
      </form>
    </section>
  );
}

"use client";
// 行程档案表单（tasks 3.3；契约见 spec S6）。空选择 = 不触碰该列（显式 null/缺 key 均为 no-op），
// 四列无"清空"产品语义（MVP 声明，见 TripProfileService 注释）。
import { useEffect, useState, type FormEvent } from "react";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";
import { track } from "../lib/track";

const CITIES = ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"] as const;
const DOC_TYPES = ["passport", "travelDocument", "other"] as const;
const PAYMENTS = ["none", "alipay", "wechat", "both"] as const;

/** 后端 fieldErrors[].code → 文案 key（与 errCopyKey 同一 A1 纪律）。 */
const FIELD_CODE_KEYS: Record<string, CopyKey> = { CITY_UNKNOWN: "form.err.CITY_UNKNOWN" };

interface Profile {
  exists: boolean;
  cityCode: string | null;
  entryDate: string | null;
  docType: string | null;
  paymentSetupStatus: string | null;
}

export function ProfileForm() {
  const [locale] = useState(detectLocale);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [cityCode, setCityCode] = useState("");
  const [entryDate, setEntryDate] = useState("");
  const [docType, setDocType] = useState("");
  const [payment, setPayment] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    (async () => {
      try {
        const me = await fetchMe();
        setSignedIn(me != null);
        if (!me) return;
        const p = await apiFetch<Profile>("/users/me/trip-profile");
        setCityCode(p.cityCode ?? "");
        setEntryDate(p.entryDate ?? "");
        setDocType(p.docType ?? "");
        setPayment(p.paymentSetupStatus ?? "");
      } catch {
        setSignedIn(false);
      }
    })();
  }, []);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function save(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    setSaved(false);
    try {
      await apiFetch("/users/me/trip-profile", {
        method: "PATCH",
        body: JSON.stringify({
          cityCode: cityCode || null,
          entryDate: entryDate || null,
          docType: docType || null,
          paymentSetupStatus: payment || null,
        }),
      });
      track("profile_save");
      setSaved(true);
    } catch (err) {
      if (err instanceof ApiError) {
        // 字段级 code（如 CITY_UNKNOWN）优先，其余按顶层 code 映射（A1：不解析 message）
        const fieldCode = err.fieldErrors?.[0]?.code;
        setErrorKey((fieldCode ? FIELD_CODE_KEYS[fieldCode] : undefined) ?? errCopyKey(err.code));
        if (err.status === 401) setSignedIn(false);
      } else {
        setErrorKey("auth.err.generic");
      }
    } finally {
      setBusy(false);
    }
  }

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return (
      <main>
        <h1>{tt("profile.title")}</h1>
        <p>{tt("profile.needAuth")}</p>
      </main>
    );
  }
  return (
    <main>
      <h1>{tt("profile.title")}</h1>
      <p>{tt("profile.subtitle")}</p>
      <form onSubmit={save} style={{ display: "grid", gap: 10, maxWidth: 360 }}>
        <label htmlFor="pf-city">{tt("profile.cityCode")}</label>
        <select id="pf-city" value={cityCode} onChange={(ev) => setCityCode(ev.target.value)}>
          <option value="">—</option>
          {CITIES.map((c) => <option key={c} value={c}>{tt(`city.${c}` as CopyKey)}</option>)}
        </select>
        <label htmlFor="pf-date">{tt("profile.entryDate")}</label>
        <input id="pf-date" type="date" value={entryDate} onChange={(ev) => setEntryDate(ev.target.value)} />
        <label htmlFor="pf-doc">{tt("profile.docType")}</label>
        <select id="pf-doc" value={docType} onChange={(ev) => setDocType(ev.target.value)}>
          <option value="">—</option>
          {DOC_TYPES.map((d) => <option key={d} value={d}>{tt(`profile.docType.${d}` as CopyKey)}</option>)}
        </select>
        <label htmlFor="pf-pay">{tt("profile.paymentSetupStatus")}</label>
        <select id="pf-pay" value={payment} onChange={(ev) => setPayment(ev.target.value)}>
          <option value="">—</option>
          {PAYMENTS.map((p) => <option key={p} value={p}>{tt(`profile.payment.${p}` as CopyKey)}</option>)}
        </select>
        {errorKey ? <p role="alert" style={{ color: "#b3261e" }}>{tt(errorKey)}</p> : null}
        {saved ? <p role="status">{tt("profile.saved")}</p> : null}
        <button type="submit" disabled={busy}>{tt(busy ? "profile.saving" : "profile.save")}</button>
      </form>
    </main>
  );
}

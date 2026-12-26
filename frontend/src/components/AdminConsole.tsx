"use client";
// 运营控制台（tasks 3.3）：登录预检（fetchMe）+ 列表/编辑/发布/下线。
// 闸门"前端预检+服务端兜底"：预检只拦明显不合规（禁用发布钮并逐条提示），
// 真判定仍在后端发布闸门（PUBLISH_GATE_FAILED 等 code→copy，A1 永不解析 message）。
import { Fragment, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";

const CITIES = ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"] as const;
const SCENARIO_TAGS = ["payment", "transit", "booking", "medical", "refund", "dining", "other"] as const;

interface AttrRow {
  id: string;
  slug: string;
  nameEn: string;
  cityCode: string;
  status: string;
}
interface CardRow {
  id: string;
  slug: string;
  title: string;
  scenarioTag: string;
  status: string;
}
interface SourceLink {
  title: string;
  url: string;
}
interface GuideDto {
  id: string;
  attractionId: string;
  bodyMd: string;
  requiresBooking: boolean;
  passportChannelNote: string | null;
  docsRequired: string[] | null;
  paymentNote: string | null;
  checklist: string[] | null;
  sourceLinks: SourceLink[];
  lastVerifiedAt: string | null;
  status: string;
}
interface AttrDetail {
  id: string;
  slug: string;
  // admin 视图不归一（S2.6）：null=未配置，编辑框显示空数组
  openHours: unknown[] | null;
  transport: unknown[] | null;
  guide: GuideDto | null;
}
interface AdminImageRow {
  id: string;
  url: string;
  alt: string | null;
  sortOrder: number;
}
interface CardDto {
  id: string;
  slug: string;
  title: string;
  bodyMd: string;
  scenarioTag: string;
  sourceLinks: SourceLink[];
  lastVerifiedAt: string;
  status: string;
}
interface GuideForm {
  bodyMd: string;
  requiresBooking: boolean;
  passportChannelNote: string;
  docsRequired: string;
  paymentNote: string;
  checklist: string;
  sourceLinks: string; // JSON 文本
  lastVerifiedAt: string;
}
interface CardForm {
  title: string;
  bodyMd: string;
  scenarioTag: string;
  sourceLinks: string;
  lastVerifiedAt: string;
}

const STATUS_KEYS: Record<string, CopyKey> = {
  draft: "admin.status.draft",
  published: "admin.status.published",
  offline: "admin.status.offline",
};

function parseLinks(raw: string): SourceLink[] | null {
  try {
    const v = JSON.parse(raw || "[]");
    return Array.isArray(v) ? (v as SourceLink[]) : null;
  } catch {
    return null;
  }
}

/** 通用 JSON 数组预检（openHours/transport 共用；形态与枚举的权威判定在后端 R6）。 */
function parseJsonArray(raw: string): unknown[] | null {
  try {
    const v = JSON.parse(raw || "[]");
    return Array.isArray(v) ? v : null;
  } catch {
    return null;
  }
}

/** 实用信息编辑态回填：admin 视图不归一，null 显示空数组（编辑后落 []）。 */
const practicalForm = (d: AttrDetail) => ({
  openHours: JSON.stringify(d.openHours ?? [], null, 2),
  transport: JSON.stringify(d.transport ?? [], null, 2),
});

/** 发布闸门的前端预检（与后端 S5.5 同步语义；真判定在后端）。 */
function gateProblems(bodyMd: string, linksRaw: string, verified: string): CopyKey[] {
  const out: CopyKey[] = [];
  if (!bodyMd.trim()) out.push("admin.gate.bodyMd");
  const links = parseLinks(linksRaw);
  if (!links || !links.some((l) => typeof l.url === "string" && /^https:\/\//i.test(l.url))) {
    out.push("admin.gate.sourceLinks");
  }
  if (verified && verified > new Date().toISOString().slice(0, 10)) out.push("admin.gate.lastVerifiedAt");
  return out;
}

// 无攻略的景点也进表单（Save 走 POST 创建首篇）；仅编辑态复用 listForm。
const EMPTY_GUIDE_FORM: GuideForm = {
  bodyMd: "", requiresBooking: false, passportChannelNote: "", docsRequired: "",
  paymentNote: "", checklist: "", sourceLinks: "[]", lastVerifiedAt: "",
};

const listForm = (g: GuideDto): GuideForm => ({
  bodyMd: g.bodyMd ?? "",
  requiresBooking: Boolean(g.requiresBooking),
  passportChannelNote: g.passportChannelNote ?? "",
  docsRequired: (g.docsRequired ?? []).join(", "),
  paymentNote: g.paymentNote ?? "",
  checklist: (g.checklist ?? []).join(", "),
  sourceLinks: JSON.stringify(g.sourceLinks ?? [], null, 2),
  lastVerifiedAt: g.lastVerifiedAt ?? "",
});

const guidePayload = (f: GuideForm) => ({
  bodyMd: f.bodyMd,
  requiresBooking: f.requiresBooking,
  passportChannelNote: f.passportChannelNote || null,
  docsRequired: f.docsRequired.split(",").map((s) => s.trim()).filter(Boolean),
  paymentNote: f.paymentNote || null,
  checklist: f.checklist.split(",").map((s) => s.trim()).filter(Boolean),
  sourceLinks: parseLinks(f.sourceLinks) ?? [],
  lastVerifiedAt: f.lastVerifiedAt || undefined,
});

export function AdminConsole() {
  const [locale] = useState(detectLocale);
  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  const [auth, setAuth] = useState<"pending" | "none" | "forbidden" | "ok">("pending");
  const [tab, setTab] = useState<"attractions" | "cards">("attractions");
  const [attrs, setAttrs] = useState<AttrRow[]>([]);
  const [cards, setCards] = useState<CardRow[]>([]);
  const [errKey, setErrKey] = useState<CopyKey | null>(null);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);

  const [attrDetail, setAttrDetail] = useState<AttrDetail | null>(null);
  const [gForm, setGForm] = useState<GuideForm | null>(null);
  const [cardEdit, setCardEdit] = useState<CardDto | null>(null);
  const [cForm, setCForm] = useState<CardForm | null>(null);
  const [aForm, setAForm] = useState({
    slug: "", nameEn: "", nameZh: "", cityCode: "CN-BJ", lat: "", lng: "",
    addressEn: "", ticketPriceNote: "", coverUrl: "", openHours: "", transport: "",
  });
  // 景点实用信息编辑（improve-guide-practical-info tasks 3.3）：JSON 文本，形态同 sourceLinks
  const [pForm, setPForm] = useState<{ openHours: string; transport: string } | null>(null);
  // 图集行编辑（add-attraction-images tasks 4.3）：保存串 PUT images 整组替换（R9 S9.2）
  const [imgForm, setImgForm] = useState<{ url: string; alt: string }[] | null>(null);

  function errKeyOf(e: unknown): CopyKey {
    if (e instanceof ApiError) {
      if (e.code === "FORBIDDEN") return "auth.err.FORBIDDEN";
      return errCopyKey(e.code);
    }
    return "auth.err.generic";
  }

  async function act(fn: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setErrKey(null);
    setDone(false);
    try {
      await fn();
      setDone(true);
    } catch (e) {
      setErrKey(errKeyOf(e));
    } finally {
      setBusy(false);
    }
  }

  async function refresh() {
    const a = await apiFetch<{ items: AttrRow[] }>("/admin/attractions");
    const c = await apiFetch<{ items: CardRow[] }>("/admin/scene-cards");
    setAttrs(a.items);
    setCards(c.items);
  }

  async function boot() {
    try {
      if (!(await fetchMe())) {
        setAuth("none");
        return;
      }
      await refresh();
      setAuth("ok");
    } catch (e) {
      setAuth(errKeyOf(e) === "auth.err.FORBIDDEN" ? "forbidden" : "ok");
      setErrKey(errKeyOf(e));
    }
  }
  useEffect(() => {
    void boot();
  }, []);

  const guideWarnings = gForm ? gateProblems(gForm.bodyMd, gForm.sourceLinks, gForm.lastVerifiedAt) : [];
  const cardWarnings = cForm ? gateProblems(cForm.bodyMd, cForm.sourceLinks, cForm.lastVerifiedAt) : [];
  // JSON 文本域本地预检：形态不对就地提示并挡住提交，避免白跑一次 400
  const jsonShapeBad = (f: { openHours: string; transport: string }) =>
    !parseJsonArray(f.openHours) || !parseJsonArray(f.transport);
  const aFormBad = jsonShapeBad(aForm);
  const pFormBad = pForm ? jsonShapeBad(pForm) : false;

  async function createAttraction(e: FormEvent) {
    e.preventDefault();
    if (aFormBad) return; // 本地预检未过不发请求
    await act(async () => {
      await apiFetch("/admin/attractions", {
        method: "POST",
        body: JSON.stringify({
          slug: aForm.slug,
          nameEn: aForm.nameEn,
          nameZh: aForm.nameZh || undefined,
          cityCode: aForm.cityCode,
          lat: aForm.lat === "" ? undefined : Number(aForm.lat),
          lng: aForm.lng === "" ? undefined : Number(aForm.lng),
          addressEn: aForm.addressEn || undefined,
          ticketPriceNote: aForm.ticketPriceNote || undefined,
          coverUrl: aForm.coverUrl || undefined,
          openHours: aForm.openHours ? parseJsonArray(aForm.openHours) : undefined,
          transport: aForm.transport ? parseJsonArray(aForm.transport) : undefined,
        }),
      });
      await refresh();
    });
  }

  async function openGuide(row: AttrRow) {
    await act(async () => {
      const d = await apiFetch<AttrDetail>(`/admin/attractions/${row.id}`);
      setAttrDetail(d);
      setGForm(d.guide ? listForm(d.guide) : EMPTY_GUIDE_FORM);
      setPForm(practicalForm(d));
      const imgs = await apiFetch<{ items: AdminImageRow[] }>(`/admin/attractions/${row.id}/images`);
      setImgForm(imgs.items.map((r) => ({ url: r.url, alt: r.alt ?? "" })));
    });
    setErrKey(null);
  }

  /** 实用信息（openHours/transport）单独 PATCH：与攻略编辑互不干扰，PATCH 局部性由后端保证。 */
  async function savePractical() {
    if (!attrDetail || !pForm) return;
    await act(async () => {
      await apiFetch(`/admin/attractions/${attrDetail.id}`, {
        method: "PATCH",
        body: JSON.stringify({
          openHours: parseJsonArray(pForm.openHours) ?? [],
          transport: parseJsonArray(pForm.transport) ?? [],
        }),
      });
      const d = await apiFetch<AttrDetail>(`/admin/attractions/${attrDetail.id}`);
      setAttrDetail(d);
      setPForm(practicalForm(d));
      await refresh();
    });
  }

  /** 图集整组替换（R9 S9.2）：全量 PUT，服务端重排 sortOrder；响应即回显，直接回填编辑态。 */
  async function saveImages() {
    if (!attrDetail || !imgForm) return;
    await act(async () => {
      const d = await apiFetch<{ items: AdminImageRow[] }>(`/admin/attractions/${attrDetail.id}/images`, {
        method: "PUT",
        body: JSON.stringify({ items: imgForm.map((r) => ({ url: r.url, alt: r.alt || null })) }),
      });
      setImgForm(d.items.map((r) => ({ url: r.url, alt: r.alt ?? "" })));
    });
  }

  async function saveGuide() {
    if (!attrDetail || !gForm) return;
    await act(async () => {
      if (attrDetail.guide) {
        await apiFetch(`/admin/guides/${attrDetail.guide.id}`, {
          method: "PATCH",
          body: JSON.stringify(guidePayload(gForm)),
        });
      } else {
        await apiFetch("/admin/guides", {
          method: "POST",
          body: JSON.stringify({ attractionId: attrDetail.id, ...guidePayload(gForm) }),
        });
      }
      // 重取详情：首篇创建后拿到 guide id，发布/下线钮立即可用。
      const d = await apiFetch<AttrDetail>(`/admin/attractions/${attrDetail.id}`);
      setAttrDetail(d);
      setGForm(d.guide ? listForm(d.guide) : EMPTY_GUIDE_FORM);
      await refresh();
    });
  }

  async function publishGuide() {
    if (!attrDetail?.guide || guideWarnings.length) return;
    await act(async () => {
      await apiFetch(`/admin/guides/${attrDetail.guide!.id}/publish`, { method: "POST", body: "{}" });
      await refresh();
    });
  }

  async function offlineGuide() {
    if (!attrDetail?.guide) return;
    await act(async () => {
      await apiFetch(`/admin/guides/${attrDetail.guide!.id}/offline`, { method: "POST", body: "{}" });
      await refresh();
    });
  }

  function attrAction(row: AttrRow, action: "publish" | "offline") {
    void act(async () => {
      await apiFetch(`/admin/attractions/${row.id}/${action}`, { method: "POST", body: "{}" });
      await refresh();
    });
  }

  function cardAction(row: CardRow, action: "publish" | "offline") {
    void act(async () => {
      await apiFetch(`/admin/scene-cards/${row.id}/${action}`, { method: "POST", body: "{}" });
      await refresh();
    });
  }

  async function openCard(row: CardRow) {
    await act(async () => {
      const c = await apiFetch<CardDto>(`/admin/scene-cards/${row.id}`);
      setCardEdit(c);
      setCForm({
        title: c.title,
        bodyMd: c.bodyMd ?? "",
        scenarioTag: c.scenarioTag,
        sourceLinks: JSON.stringify(c.sourceLinks ?? [], null, 2),
        lastVerifiedAt: c.lastVerifiedAt ?? "",
      });
    });
    setErrKey(null);
  }

  async function saveCard() {
    if (!cForm) return;
    await act(async () => {
      const payload = {
        ...(cardEdit ? {} : { slug: window.prompt(t("admin.field.slug", undefined, locale)) ?? "" }),
        title: cForm.title,
        bodyMd: cForm.bodyMd,
        scenarioTag: cForm.scenarioTag,
        sourceLinks: parseLinks(cForm.sourceLinks) ?? [],
        lastVerifiedAt: cForm.lastVerifiedAt || undefined,
      };
      if (cardEdit) {
        await apiFetch(`/admin/scene-cards/${cardEdit.id}`, { method: "PATCH", body: JSON.stringify(payload) });
      } else {
        await apiFetch("/admin/scene-cards", { method: "POST", body: JSON.stringify(payload) });
      }
      await refresh();
    });
  }

  if (auth === "pending") return <p>…</p>;
  if (auth === "none") {
    return (
      <p>
        {tt("admin.needAuth")} <Link href="/">{tt("auth.signIn")}</Link>
      </p>
    );
  }
  if (auth === "forbidden") return <p role="alert">{tt("auth.err.FORBIDDEN")}</p>;

  const status = (s: string) => tt(STATUS_KEYS[s] ?? "auth.err.generic");
  const feedback = (
    <>
      {errKey && <p role="alert">{tt(errKey)}</p>}
      {done && <p>{tt("admin.done")}</p>}
    </>
  );

  return (
    <main>
      <h1>{tt("admin.title")}</h1>
      {feedback}
      <p>
        <button type="button" onClick={() => setTab("attractions")}>{tt("admin.tabsAttractions")}</button>{" "}
        <button type="button" onClick={() => setTab("cards")}>{tt("admin.tabsCards")}</button>
      </p>

      {tab === "attractions" && (
        <>
          <table>
            <tbody>
              {attrs.map((row) => (
                <tr key={row.id}>
                  <td>
                    {row.nameEn} <code>{row.slug}</code>
                  </td>
                  <td>{status(row.status)}</td>
                  <td>
                    {row.status !== "published" && (
                      <button type="button" onClick={() => attrAction(row, "publish")}>{tt("admin.action.publish")}</button>
                    )}
                    {row.status === "published" && (
                      <button type="button" onClick={() => attrAction(row, "offline")}>{tt("admin.action.offline")}</button>
                    )}{" "}
                    <button type="button" onClick={() => void openGuide(row)}>{tt("admin.editGuide")}</button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>

          <h2>{tt("admin.newAttraction")}</h2>
          <form onSubmit={createAttraction}>
            {(
              [
                ["slug", "admin.field.slug"],
                ["nameEn", "admin.field.nameEn"],
                ["nameZh", "admin.field.nameZh"],
                ["addressEn", "admin.field.addressEn"],
                ["lat", "admin.field.lat"],
                ["lng", "admin.field.lng"],
                ["ticketPriceNote", "admin.field.ticketPriceNote"],
                ["coverUrl", "admin.field.coverUrl"],
              ] as [keyof typeof aForm, CopyKey][]
            ).map(([k, label]) => (
              <label key={k}>
                {tt(label)}{" "}
                <input
                  value={aForm[k]}
                  onChange={(e) => setAForm({ ...aForm, [k]: e.target.value })}
                />
              </label>
            ))}
            <label>
              {tt("profile.cityCode")}{" "}
              <select value={aForm.cityCode} onChange={(e) => setAForm({ ...aForm, cityCode: e.target.value })}>
                {CITIES.map((c) => (
                  <option key={c} value={c}>
                    {t(`city.${c}` as const satisfies CopyKey, undefined, locale)}
                  </option>
                ))}
              </select>
            </label>
            {(
              [
                ["openHours", "admin.field.openHours"],
                ["transport", "admin.field.transport"],
              ] as [keyof typeof aForm, CopyKey][]
            ).map(([k, label]) => (
              <label key={k}>
                {tt(label)}{" "}
                <textarea
                  rows={4}
                  value={aForm[k]}
                  onChange={(e) => setAForm({ ...aForm, [k]: e.target.value })}
                />
              </label>
            ))}
            {aFormBad && <p role="alert">{tt("admin.jsonShape")}</p>}
            <button type="submit" disabled={busy || aFormBad}>
              {tt("admin.action.create")}
            </button>
          </form>

          {attrDetail && pForm && (
            <section>
              <h2>
                {tt("admin.editAttraction")} · <code>{attrDetail.slug}</code>
              </h2>
              {(
                [
                  ["openHours", "admin.field.openHours"],
                  ["transport", "admin.field.transport"],
                ] as ["openHours" | "transport", CopyKey][]
              ).map(([k, label]) => (
                <label key={k}>
                  {tt(label)}{" "}
                  <textarea
                    rows={4}
                    value={pForm[k]}
                    onChange={(e) => setPForm({ ...pForm, [k]: e.target.value })}
                  />
                </label>
              ))}
              {pFormBad && <p role="alert">{tt("admin.jsonShape")}</p>}
              <button type="button" disabled={busy || pFormBad} onClick={() => void savePractical()}>
                {tt("admin.action.save")}
              </button>
            </section>
          )}

          {attrDetail && imgForm && (
            // 图集行编辑：无本地预检——url/alt/条数/去重的权威判定全在后端 R9 S9.4（400 fieldErrors 现形）
            <section>
              <h2>
                {tt("admin.editImages")} · <code>{attrDetail.slug}</code>
              </h2>
              {imgForm.map((row, i) => (
                <Fragment key={i}>
                  <label>
                    {tt("admin.field.imageUrl")}{" "}
                    <input
                      value={row.url}
                      onChange={(e) => setImgForm(imgForm.map((r, j) => (j === i ? { ...r, url: e.target.value } : r)))}
                    />
                  </label>{" "}
                  <label>
                    {tt("admin.field.imageAlt")}{" "}
                    <input
                      value={row.alt}
                      onChange={(e) => setImgForm(imgForm.map((r, j) => (j === i ? { ...r, alt: e.target.value } : r)))}
                    />
                  </label>{" "}
                  <button type="button" disabled={busy} onClick={() => setImgForm(imgForm.filter((_, j) => j !== i))}>
                    {tt("admin.action.removeImage")}
                  </button>
                  <br />
                </Fragment>
              ))}
              <p>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => setImgForm([...imgForm, { url: "", alt: "" }])}
                >
                  {tt("admin.action.addImage")}
                </button>{" "}
                <button type="button" disabled={busy} onClick={() => void saveImages()}>
                  {tt("admin.action.save")}
                </button>
              </p>
            </section>
          )}

          {attrDetail && (
            <section>
              <h2>
                {tt("admin.editGuide")} · <code>{attrDetail.slug}</code>
              </h2>
              {!attrDetail.guide && <p>{tt("admin.guideNone")}</p>}
              {gForm && (
                <>
                  <label>
                    {tt("admin.field.bodyMd")}{" "}
                    <textarea rows={10} value={gForm.bodyMd}
                      onChange={(e) => setGForm({ ...gForm, bodyMd: e.target.value })} />
                  </label>
                  <label>
                    <input type="checkbox" checked={gForm.requiresBooking}
                      onChange={(e) => setGForm({ ...gForm, requiresBooking: e.target.checked })} />{" "}
                    {tt("guide.booking")}
                  </label>
                  <label>
                    {tt("guide.docs")}{" "}
                    <input value={gForm.docsRequired}
                      onChange={(e) => setGForm({ ...gForm, docsRequired: e.target.value })} />
                  </label>
                  <label>
                    {tt("guide.payment")}{" "}
                    <input value={gForm.paymentNote}
                      onChange={(e) => setGForm({ ...gForm, paymentNote: e.target.value })} />
                  </label>
                  <label>
                    {tt("guide.checklist")}{" "}
                    <input value={gForm.checklist}
                      onChange={(e) => setGForm({ ...gForm, checklist: e.target.value })} />
                  </label>
                  <label>
                    {tt("admin.field.sourceLinks")}{" "}
                    <textarea rows={4} value={gForm.sourceLinks}
                      onChange={(e) => setGForm({ ...gForm, sourceLinks: e.target.value })} />
                  </label>
                  <label>
                    {tt("admin.field.lastVerifiedAt")}{" "}
                    <input type="date" value={gForm.lastVerifiedAt}
                      onChange={(e) => setGForm({ ...gForm, lastVerifiedAt: e.target.value })} />
                  </label>
                  {guideWarnings.map((w) => (
                    <p key={w} role="alert">
                      {tt(w)}
                    </p>
                  ))}
                  <p>
                    <button type="button" onClick={() => void saveGuide()} disabled={busy}>
                      {tt("admin.action.save")}
                    </button>{" "}
                    <button type="button" onClick={() => void publishGuide()}
                      disabled={busy || !attrDetail.guide || guideWarnings.length > 0}>
                      {tt("admin.action.publish")}
                    </button>{" "}
                    <button type="button" onClick={() => void offlineGuide()} disabled={busy || !attrDetail.guide}>
                      {tt("admin.action.offline")}
                    </button>
                  </p>
                </>
              )}
            </section>
          )}
        </>
      )}

      {tab === "cards" && (
        <>
          <table>
            <tbody>
              {cards.map((row) => (
                <tr key={row.id}>
                  <td>
                    {row.title} <code>{row.slug}</code>{" "}
                    <span>{tt(`tag.${row.scenarioTag}` as CopyKey)}</span>
                  </td>
                  <td>{status(row.status)}</td>
                  <td>
                    {row.status !== "published" && (
                      <button type="button" onClick={() => cardAction(row, "publish")}>{tt("admin.action.publish")}</button>
                    )}
                    {row.status === "published" && (
                      <button type="button" onClick={() => cardAction(row, "offline")}>{tt("admin.action.offline")}</button>
                    )}{" "}
                    <button type="button" onClick={() => void openCard(row)}>{tt("admin.action.save")}</button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>

          <h2>{cardEdit ? tt("admin.action.save") : tt("admin.newCard")}</h2>
          {(() => {
            const f = cForm ?? { title: "", bodyMd: "", scenarioTag: "payment", sourceLinks: "[]", lastVerifiedAt: "" };
            const set = (patch: Partial<CardForm>) => setCForm({ ...f, ...patch });
            return (
              <Fragment>
                <label>
                  {tt("admin.field.title")} <input value={f.title} onChange={(e) => set({ title: e.target.value })} />
                </label>
                <label>
                  {tt("admin.field.bodyMd")}{" "}
                  <textarea rows={8} value={f.bodyMd} onChange={(e) => set({ bodyMd: e.target.value })} />
                </label>
                <label>
                  {tt("card.tag")}{" "}
                  <select value={f.scenarioTag} onChange={(e) => set({ scenarioTag: e.target.value })}>
                    {SCENARIO_TAGS.map((s) => (
                      <option key={s} value={s}>
                        {t(`tag.${s}` as const satisfies CopyKey, undefined, locale)}
                      </option>
                    ))}
                  </select>
                </label>
                <label>
                  {tt("admin.field.sourceLinks")}{" "}
                  <textarea rows={4} value={f.sourceLinks} onChange={(e) => set({ sourceLinks: e.target.value })} />
                </label>
                <label>
                  {tt("admin.field.lastVerifiedAt")}{" "}
                  <input type="date" value={f.lastVerifiedAt} onChange={(e) => set({ lastVerifiedAt: e.target.value })} />
                </label>
                {cardWarnings.map((w) => (
                  <p key={w} role="alert">
                    {tt(w)}
                  </p>
                ))}
                <button type="button" onClick={() => void saveCard()} disabled={busy}>
                  {cardEdit ? tt("admin.action.save") : tt("admin.action.create")}
                </button>{" "}
                <button type="button" onClick={() => { setCardEdit(null); setCForm(null); }}>
                  {tt("admin.newCard")}
                </button>
              </Fragment>
            );
          })()}
        </>
      )}
    </main>
  );
}

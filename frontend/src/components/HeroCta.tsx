"use client";
// S6.2 hero CTA：登录直达 /ask；匿名先拉起登录浮层、成功后携带进入（qa/account 衔接收在前端）。
// 登录态在点击时经 BFF 现查（首页多数为匿名流量，不预取）；/ask 页由 add-ai-assistant 提供，
// 其落地前此处为已登记的过渡 404。
import { useState } from "react";
import { useRouter } from "next/navigation";
import { detectLocale, t } from "../lib/copy";
import { ASK_PATH, heroClickPlan } from "../lib/home";
import { fetchMe } from "../lib/session";
import { track } from "../lib/track";
import { AuthModal } from "./AuthModal";

export function HeroCta({ className }: { className?: string } = {}) {
  const router = useRouter();
  const [locale] = useState(detectLocale);
  const [modal, setModal] = useState(false);

  async function onClick() {
    track("home_cta_click", { ctaType: "hero" });
    const me = await fetchMe().catch(() => null);
    if (heroClickPlan(me !== null) === "navigate") router.push(ASK_PATH);
    else setModal(true);
  }

  return (
    <div className={className}>
      <button type="button" onClick={onClick}>
        {t("home.hero.cta", undefined, locale)}
      </button>
      {modal ? (
        <AuthModal
          initialMode="login"
          onClose={() => setModal(false)}
          onAuthed={() => {
            setModal(false);
            router.push(ASK_PATH);
          }}
        />
      ) : null}
    </div>
  );
}

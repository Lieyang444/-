"use client";
// 场景 tile（S6.2/S6.3）：点击上报 home_cta_click 后 Link 照常导航（onClick 不拦截跳转）。
import type { ReactNode } from "react";
import Link from "next/link";
import { track } from "../lib/track";

export function CtaLink({
  href,
  props,
  children,
}: {
  href: string;
  props: Record<string, string>;
  children: ReactNode;
}) {
  return (
    <Link href={href} onClick={() => track("home_cta_click", props)}>
      {children}
    </Link>
  );
}

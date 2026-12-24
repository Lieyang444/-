"use client";
// S6.3 home_section_view：区块首次入视口上报一次（每页每区块 1 次：命中即 disconnect）。
// IO 缺失（异常环境）静默不报——曝光宁缺勿重，点击事件不受影响。
import { useEffect, useRef, type ReactNode } from "react";
import { track } from "../lib/track";

export function SectionViewTracker({
  section,
  className,
  children,
}: {
  section: string;
  className?: string;
  children: ReactNode;
}) {
  const ref = useRef<HTMLElement | null>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el || typeof IntersectionObserver === "undefined") return;
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) {
        track("home_section_view", { section });
        io.disconnect();
      }
    });
    io.observe(el);
    return () => io.disconnect();
  }, [section]);
  return (
    <section ref={ref} className={className}>
      {children}
    </section>
  );
}

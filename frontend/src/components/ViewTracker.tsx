"use client";
// 阅读事件挂载即上报一次（tasks 3.4，事件名编译期白名单在 lib/track）。
import { useEffect } from "react";
import { track, type TrackEvent } from "../lib/track";

export function ViewTracker({
  event,
  props,
}: {
  event: TrackEvent;
  props?: Record<string, string | number | boolean>;
}) {
  const serialized = JSON.stringify(props ?? {});
  useEffect(() => {
    track(event, JSON.parse(serialized) as Record<string, string | number | boolean>);
  }, [event, serialized]);
  return null;
}

// PWA shell SW（tasks 3.5）：缓存壳与静态资产；/api/** 与 SSE 永不缓存（含写请求直连网络）。
const SHELL = ["/", "/offline.html", "/manifest.webmanifest"];
const SHELL_CACHE = "shell-v1";

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(SHELL_CACHE)
      .then((cache) => cache.addAll(SHELL))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(self.clients.claim());
});

self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  if (event.request.method !== "GET" || url.pathname.startsWith("/api/")) return; // API/SSE/写：不缓存不拦截

  if (url.pathname.startsWith("/_next/static/") || url.pathname.startsWith("/icons/")) {
    event.respondWith(
      caches.match(event.request).then(
        (hit) =>
          hit ??
          fetch(event.request).then((res) => {
            const copy = res.clone();
            caches.open(SHELL_CACHE).then((cache) => cache.put(event.request, copy));
            return res;
          }),
      ),
    );
    return;
  }

  if (event.request.mode === "navigate") {
    // 导航：网络优先；断网回退首页壳，再退离线页。
    event.respondWith(
      fetch(event.request).catch(() =>
        caches.match("/").then((hit) => hit ?? caches.match("/offline.html")),
      ),
    );
  }
});

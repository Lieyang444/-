import type { NextConfig } from "next";

// architecture.md §5：产物为 standalone node 构建（唯一公网入口，nginx → 本进程）。
const nextConfig: NextConfig = {
  output: "standalone",
};

export default nextConfig;

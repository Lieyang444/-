import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// dev 走同源代理，浏览器不产生跨域请求（architecture.md §4 dev 行）；
// 生产为 nginx 同源部署，构建产物不含后端地址。
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      "/api": {
        target: "http://localhost:8090",
        changeOrigin: true,
      },
    },
  },
});

import type { Metadata, Viewport } from "next";
import type { ReactNode } from "react";
// 品牌字体自托管（2026-12-24 杂志化改版）：Bodoni Moda（Didone 衬线，刊名/大标题）
// + Archivo Variable（标签/正文，带 wdth 轴）。构建期打包 woff2，运行期零外部字体请求。
import "@fontsource-variable/archivo/wght.css";
import "@fontsource/bodoni-moda/latin-400.css";
import "@fontsource/bodoni-moda/latin-400-italic.css";
import "@fontsource/bodoni-moda/latin-700.css";
import "@fontsource/bodoni-moda/latin-700-italic.css";
import "@fontsource/bodoni-moda/latin-900.css";
import "./globals.css";
import { SwRegister } from "../components/SwRegister";

export const metadata: Metadata = {
  title: "WanderChina",
  description: "WanderChina — guides, AI answers and scenario cards for your trip to China.",
  manifest: "/manifest.webmanifest",
};

export const viewport: Viewport = { themeColor: "#141414" };

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="en">
      <body>
        {children}
        <SwRegister />
      </body>
    </html>
  );
}

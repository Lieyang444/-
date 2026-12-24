import type { Metadata, Viewport } from "next";
import type { ReactNode } from "react";
import "./globals.css";
import { SwRegister } from "../components/SwRegister";

export const metadata: Metadata = {
  title: "My First Project",
  description: "Content + AI travel platform (MVP)",
  manifest: "/manifest.webmanifest",
};

export const viewport: Viewport = { themeColor: "#222222" };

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

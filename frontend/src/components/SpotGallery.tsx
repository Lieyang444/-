// 景点多图轮播（add-mock-spot-detail tasks 2.3，design D3）：
// 索引走纯函数 stepGalleryIndex（首尾循环、空图 sentinel），支持按钮、缩略图与键盘左右键。
"use client";
import { useEffect, useState } from "react";
import { ChevronLeft, ChevronRight } from "lucide-react";
import { FALLBACK, detectLocale, t, type Locale } from "../lib/copy";
import { stepGalleryIndex, type SpotImage } from "../lib/spots";
import styles from "../app/spots/[id]/detail.module.css";

export function SpotGallery({ images, nameEn }: { images: SpotImage[]; nameEn: string }) {
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  const [index, setIndex] = useState(0);
  useEffect(() => setLocale(detectLocale()), []);

  const total = images.length;
  const current = total > 0 ? Math.min(index, total - 1) : -1;

  function step(delta: 1 | -1) {
    const next = stepGalleryIndex(current, total, delta);
    if (next >= 0) setIndex(next);
  }

  return (
    <section
      className={styles.gallery}
      aria-label={t("spotDetail.gallery", undefined, locale)}
      tabIndex={0}
      onKeyDown={(e) => {
        if (e.key === "ArrowLeft") {
          e.preventDefault();
          step(-1);
        } else if (e.key === "ArrowRight") {
          e.preventDefault();
          step(1);
        }
      }}
    >
      <div className={styles.stage}>
        {current >= 0 ? (
          <img className={styles.mainImage} src={images[current].url} alt={images[current].alt ?? nameEn} />
        ) : (
          <div className={styles.mainPlaceholder} />
        )}
        {total > 1 ? (
          <>
            <button
              type="button"
              className={`${styles.arrow} ${styles.prev}`}
              aria-label={t("spotDetail.prevImage", undefined, locale)}
              onClick={() => step(-1)}
            >
              <ChevronLeft size={22} />
            </button>
            <button
              type="button"
              className={`${styles.arrow} ${styles.next}`}
              aria-label={t("spotDetail.nextImage", undefined, locale)}
              onClick={() => step(1)}
            >
              <ChevronRight size={22} />
            </button>
            <span className={styles.counter}>
              {t("spotDetail.imagePosition", { current: current + 1, total }, locale)}
            </span>
          </>
        ) : null}
      </div>
      {total > 1 ? (
        <div className={styles.thumbs}>
          {images.map((img, i) => (
            <button
              key={img.url}
              type="button"
              className={styles.thumb}
              aria-current={i === current ? "true" : undefined}
              aria-label={t("spotDetail.imagePosition", { current: i + 1, total }, locale)}
              onClick={() => setIndex(i)}
            >
              <img src={img.url} alt="" loading="lazy" />
            </button>
          ))}
        </div>
      ) : null}
    </section>
  );
}

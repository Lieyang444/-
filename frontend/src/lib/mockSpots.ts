// 15 条景点假数据（add-mock-spot-list tasks 1.3，design D3/D4）。
// mock 先行：只供 /spots 使用，不接后端/BFF；将来换真数据时逐条把 coverUrl 换成真实 URL 即可，
// 组件不感知 URL 来源。封面为本地确定性 SVG data URI，离线/弱网必渲染、无外部图床依赖。
import type { CityCode, Spot } from "./spots";

const ACCENTS = ["#e8442e", "#c8553d", "#d97a28", "#b23a2b", "#e06d3b"];

// 只用纸白/墨黑/朱红三色系统与确定性几何构图，复用首页杂志化视觉语言。
// data URI 中的 SVG 省略 xmlns（HTML <img> 可直接解析），避免 URL 里出现外部域名。
function svgCover(seed: number, cityCode: CityCode): string {
  const accent = ACCENTS[seed % ACCENTS.length];
  const sunX = 170 + ((seed * 83) % 460);
  const sunR = 70 + ((seed * 17) % 55);
  const ridgeA = 300 + ((seed * 29) % 70);
  const ridgeB = 340 + ((seed * 41) % 60);
  const svg = `<svg width="800" height="520" viewBox="0 0 800 520" fill="none"><rect width="800" height="520" fill="#f7f4ee"/><circle cx="${sunX}" cy="170" r="${sunR}" fill="${accent}" fill-opacity="0.9"/><path d="M0 ${ridgeA} L220 ${ridgeA - 110} L440 ${ridgeA + 20} L640 ${ridgeA - 90} L800 ${ridgeA + 10} V520 H0 Z" fill="#141414" fill-opacity="0.88"/><path d="M0 ${ridgeB} L260 ${ridgeB - 60} L520 ${ridgeB + 30} L800 ${ridgeB - 45} V520 H0 Z" fill="${accent}" fill-opacity="0.82"/><rect x="24" y="24" width="752" height="472" stroke="#141414" stroke-opacity="0.28" stroke-width="2"/><text x="56" y="86" fill="#141414" font-family="Georgia, serif" font-size="30" letter-spacing="6">${cityCode}</text><text x="744" y="468" text-anchor="end" fill="#f7f4ee" font-family="Georgia, serif" font-size="22" letter-spacing="4">WANDERCHINA · ${String(seed + 1).padStart(2, "0")}</text></svg>`;
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

const RAW: Omit<Spot, "coverUrl">[] = [
  { id: "great-wall", nameZh: "万里长城", nameEn: "The Great Wall", cityCode: "CN-BJ", rating: 4.9, tags: ["heritage", "architecture", "scenic"] },
  { id: "forbidden-city", nameZh: "故宫博物院", nameEn: "The Forbidden City", cityCode: "CN-BJ", rating: 4.9, tags: ["heritage", "museum", "architecture"] },
  { id: "summer-palace", nameZh: "颐和园", nameEn: "Summer Palace", cityCode: "CN-BJ", rating: 4.7, tags: ["heritage", "scenic", "nature"] },
  { id: "the-bund", nameZh: "外滩", nameEn: "The Bund", cityCode: "CN-SH", rating: 4.7, tags: ["architecture", "nightlife", "scenic"] },
  { id: "yu-garden", nameZh: "豫园", nameEn: "Yu Garden", cityCode: "CN-SH", rating: 4.5, tags: ["heritage", "architecture", "food"] },
  { id: "terracotta-army", nameZh: "秦始皇兵马俑", nameEn: "Terracotta Army", cityCode: "CN-XA", rating: 4.9, tags: ["heritage", "museum"] },
  { id: "xian-city-wall", nameZh: "西安城墙", nameEn: "Xi'an City Wall", cityCode: "CN-XA", rating: 4.7, tags: ["heritage", "architecture", "family"] },
  { id: "giant-panda-base", nameZh: "成都大熊猫繁育研究基地", nameEn: "Giant Panda Breeding Research Base", cityCode: "CN-CD", rating: 4.8, tags: ["nature", "family"] },
  { id: "jinli-street", nameZh: "锦里古街", nameEn: "Jinli Ancient Street", cityCode: "CN-CD", rating: 4.4, tags: ["food", "nightlife", "heritage"] },
  { id: "hongyadong", nameZh: "洪崖洞", nameEn: "Hongyadong", cityCode: "CN-CQ", rating: 4.5, tags: ["architecture", "nightlife", "food"] },
  { id: "three-gorges-dam", nameZh: "三峡大坝", nameEn: "Three Gorges Dam", cityCode: "CN-CQ", rating: 4.4, tags: ["scenic", "nature", "family"] },
  { id: "west-lake", nameZh: "西湖", nameEn: "West Lake", cityCode: "CN-HZ", rating: 4.8, tags: ["nature", "scenic", "heritage"] },
  { id: "lingyin-temple", nameZh: "灵隐寺", nameEn: "Lingyin Temple", cityCode: "CN-HZ", rating: 4.6, tags: ["heritage", "nature", "scenic"] },
  { id: "canton-tower", nameZh: "广州塔", nameEn: "Canton Tower", cityCode: "CN-GZ", rating: 4.6, tags: ["architecture", "nightlife", "scenic"] },
  { id: "window-of-the-world", nameZh: "世界之窗", nameEn: "Window of the World", cityCode: "CN-SZ", rating: 4.3, tags: ["family", "architecture", "nightlife"] },
];

export const mockSpots: Spot[] = RAW.map((spot, index) => ({
  ...spot,
  coverUrl: svgCover(index, spot.cityCode),
}));

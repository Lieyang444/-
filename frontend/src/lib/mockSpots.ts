// 15 条景点假数据（add-mock-spot-list tasks 1.3；add-mock-spot-detail 1.3 扩展图集与基础信息）。
// mock 先行：只供 /spots 与 /spots/[id] 使用，不接后端/BFF；将来换真数据时逐条替换 coverUrl 与 images 即可，
// 组件不感知 URL 来源。图集为本地确定性 SVG data URI，离线/弱网必渲染、无外部图床依赖。
import type { CityCode, Spot } from "./spots";

const ACCENTS = ["#e8442e", "#c8553d", "#d97a28", "#b23a2b", "#e06d3b"];

// 只用纸白/墨黑/朱红三色系统与确定性几何构图，复用首页杂志化视觉语言。
// data URI 中的 SVG 省略 xmlns（HTML <img> 可直接解析），避免 URL 里出现外部域名。
function svgCover(seed: number, cityCode: CityCode, variant: number): string {
  const k = seed * 3 + variant;
  const accent = ACCENTS[k % ACCENTS.length];
  const sunX = 150 + ((k * 83) % 500);
  const sunY = 120 + ((variant * 47) % 90);
  const sunR = 66 + ((k * 17) % 55);
  const ridgeA = 285 + ((k * 29) % 75);
  const ridgeB = 330 + ((k * 41) % 65);
  const svg = `<svg width="800" height="520" viewBox="0 0 800 520" fill="none"><rect width="800" height="520" fill="#f7f4ee"/><circle cx="${sunX}" cy="${sunY}" r="${sunR}" fill="${accent}" fill-opacity="0.9"/><path d="M0 ${ridgeA} L220 ${ridgeA - 110} L440 ${ridgeA + 20} L640 ${ridgeA - 90} L800 ${ridgeA + 10} V520 H0 Z" fill="#141414" fill-opacity="0.88"/><path d="M0 ${ridgeB} L260 ${ridgeB - 60} L520 ${ridgeB + 30} L800 ${ridgeB - 45} V520 H0 Z" fill="${accent}" fill-opacity="0.82"/><rect x="24" y="24" width="752" height="472" stroke="#141414" stroke-opacity="0.28" stroke-width="2"/><text x="56" y="86" fill="#141414" font-family="Georgia, serif" font-size="30" letter-spacing="6">${cityCode}</text><text x="744" y="468" text-anchor="end" fill="#f7f4ee" font-family="Georgia, serif" font-size="22" letter-spacing="4">WANDERCHINA · ${String(seed + 1).padStart(2, "0")}/${variant + 1}</text></svg>`;
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

const RAW: Omit<Spot, "coverUrl" | "images">[] = [
  { id: "great-wall", nameZh: "万里长城", nameEn: "The Great Wall", cityCode: "CN-BJ", rating: 4.9, tags: ["heritage", "architecture", "scenic"], summaryZh: "依山脊蜿蜒的明代关隘，清晨与落日时分最有层次。", summaryEn: "Ming dynasty ramparts winding along the mountain ridges, best at sunrise or dusk.", openHours: "07:30–17:30", ticketPriceNote: "From ¥40", addressEn: "Badaling, Yanqing District, Beijing" },
  { id: "forbidden-city", nameZh: "故宫博物院", nameEn: "The Forbidden City", cityCode: "CN-BJ", rating: 4.9, tags: ["heritage", "museum", "architecture"], summaryZh: "明清两代皇宫，中轴线与院落尺度是理解古都的起点。", summaryEn: "The imperial palace of the Ming and Qing dynasties, anchored on Beijing's central axis.", openHours: "08:30–17:00 (closed Mon)", ticketPriceNote: "From ¥40", addressEn: "4 Jing Shan Qian St, Dongcheng District, Beijing" },
  { id: "summer-palace", nameZh: "颐和园", nameEn: "Summer Palace", cityCode: "CN-BJ", rating: 4.7, tags: ["heritage", "scenic", "nature"], summaryZh: "昆明湖与万寿山构成的皇家园林，长廊与十七孔桥值得慢走。", summaryEn: "A royal garden of Kunming Lake and Longevity Hill, with the Long Corridor and Seventeen-Arch Bridge.", openHours: "06:30–18:00", ticketPriceNote: "From ¥30", addressEn: "19 Xinjian Gongmen Rd, Haidian District, Beijing" },
  { id: "the-bund", nameZh: "外滩", nameEn: "The Bund", cityCode: "CN-SH", rating: 4.7, tags: ["architecture", "nightlife", "scenic"], summaryZh: "黄浦江西岸的万国建筑群，入夜后与陆家嘴天际线隔江相望。", summaryEn: "Colonial-era facades along the Huangpu River, facing the Lujiazui skyline after dark.", openHours: "Open 24 hours", ticketPriceNote: "Free", addressEn: "Zhongshan East 1st Rd, Huangpu District, Shanghai" },
  { id: "yu-garden", nameZh: "豫园", nameEn: "Yu Garden", cityCode: "CN-SH", rating: 4.5, tags: ["heritage", "architecture", "food"], summaryZh: "明代江南古典园林，九曲桥与湖心亭茶楼紧邻老城厢小吃街。", summaryEn: "A Ming-era Jiangnan garden beside the Nine-Zigzag Bridge and old-city snack lanes.", openHours: "09:00–16:30", ticketPriceNote: "From ¥40", addressEn: "218 Anren St, Huangpu District, Shanghai" },
  { id: "terracotta-army", nameZh: "秦始皇兵马俑", nameEn: "Terracotta Army", cityCode: "CN-XA", rating: 4.9, tags: ["heritage", "museum"], summaryZh: "千人千面的陶俑军阵，一号坑的横向展开最具冲击力。", summaryEn: "Life-size clay legions of the first emperor; Pit 1 is the most sweeping view.", openHours: "08:30–18:30", ticketPriceNote: "From ¥120", addressEn: "Lintong District, Xi'an, Shaanxi" },
  { id: "xian-city-wall", nameZh: "西安城墙", nameEn: "Xi'an City Wall", cityCode: "CN-XA", rating: 4.7, tags: ["heritage", "architecture", "family"], summaryZh: "保存完整的明代城垣，可骑行一圈俯瞰老城棋格街巷。", summaryEn: "An intact Ming city wall; cycling the full circuit gives a grid-view of the old town.", openHours: "08:00–22:00", ticketPriceNote: "From ¥54", addressEn: "South Gate, Beilin District, Xi'an, Shaanxi" },
  { id: "giant-panda-base", nameZh: "成都大熊猫繁育研究基地", nameEn: "Giant Panda Breeding Research Base", cityCode: "CN-CD", rating: 4.8, tags: ["nature", "family"], summaryZh: "清晨熊猫最活跃，月亮产房与幼年园是人气最高的两处。", summaryEn: "Pandas are most active in the early morning; the nursery and cub zones draw the biggest crowds.", openHours: "07:30–18:00", ticketPriceNote: "From ¥55", addressEn: "1375 Xiongmao Ave, Chenghua District, Chengdu" },
  { id: "jinli-street", nameZh: "锦里古街", nameEn: "Jinli Ancient Street", cityCode: "CN-CD", rating: 4.4, tags: ["food", "nightlife", "heritage"], summaryZh: "紧邻武侯祠的川西民居街巷，灯笼亮起后适合边逛边尝小吃。", summaryEn: "A laneside quarter beside Wuhou Shrine, lined with lanterns and Sichuan snacks after dusk.", openHours: "Open 24 hours", ticketPriceNote: "Free", addressEn: "231 Wuhou Ci St, Wuhou District, Chengdu" },
  { id: "hongyadong", nameZh: "洪崖洞", nameEn: "Hongyadong", cityCode: "CN-CQ", rating: 4.5, tags: ["architecture", "nightlife", "food"], summaryZh: "依崖而建的吊脚楼群，夜景最佳机位在嘉陵江对岸。", summaryEn: "Stilted cliffside buildings whose night lights look best from across the Jialing River.", openHours: "11:00–23:00", ticketPriceNote: "Free", addressEn: "1 Cangbai Rd, Yuzhong District, Chongqing" },
  { id: "three-gorges-dam", nameZh: "三峡大坝", nameEn: "Three Gorges Dam", cityCode: "CN-CQ", rating: 4.4, tags: ["scenic", "nature", "family"], summaryZh: "长江上的巨型水利工程，坛子岭观景台可俯瞰五级船闸。", summaryEn: "The vast Yangtze dam complex; Tanziling overlook takes in the five-tier ship lock.", openHours: "08:00–17:30", ticketPriceNote: "Free (tour fee applies)", addressEn: "Sandouping, Yiling District, Yichang / Chongqing corridor" },
  { id: "west-lake", nameZh: "西湖", nameEn: "West Lake", cityCode: "CN-HZ", rating: 4.8, tags: ["nature", "scenic", "heritage"], summaryZh: "苏堤与断桥串起湖山十景，环湖步行或摇橹船都从容。", summaryEn: "Su Causeway and Broken Bridge link the lake's classic views, on foot or by rowboat.", openHours: "Open 24 hours", ticketPriceNote: "Free", addressEn: "1 Hubin Rd, Xihu District, Hangzhou" },
  { id: "lingyin-temple", nameZh: "灵隐寺", nameEn: "Lingyin Temple", cityCode: "CN-HZ", rating: 4.6, tags: ["heritage", "nature", "scenic"], summaryZh: "飞来峰下千年古刹，石刻造像与山间林荫同样值得驻足。", summaryEn: "A millennium-old temple beneath Feilai Feng, with carved grottoes and shaded hillside paths.", openHours: "07:00–18:00", ticketPriceNote: "From ¥45", addressEn: "1 Fayun Lane, Xihu District, Hangzhou" },
  { id: "canton-tower", nameZh: "广州塔", nameEn: "Canton Tower", cityCode: "CN-GZ", rating: 4.6, tags: ["architecture", "nightlife", "scenic"], summaryZh: "珠江畔的纤细塔身，傍晚登观光层可看江面与城市灯海。", summaryEn: "A slender landmark on the Pearl River; the observation deck catches the evening skyline.", openHours: "09:30–22:30", ticketPriceNote: "From ¥150", addressEn: "222 Yuejiang West Rd, Haizhu District, Guangzhou" },
  { id: "window-of-the-world", nameZh: "世界之窗", nameEn: "Window of the World", cityCode: "CN-SZ", rating: 4.3, tags: ["family", "architecture", "nightlife"], summaryZh: "微缩地标主题公园，夜间演出与烟花是亲子游的常见收尾。", summaryEn: "A miniature-landmark theme park whose evening shows cap a family day out.", openHours: "09:30–21:30", ticketPriceNote: "From ¥200", addressEn: "9037 Shennan Blvd, Nanshan District, Shenzhen" },
];

export const mockSpots: Spot[] = RAW.map((spot, index) => {
  const images = [0, 1, 2].map((variant) => ({
    url: svgCover(index, spot.cityCode, variant),
    alt: `${spot.nameEn} — view ${variant + 1}`,
  }));
  return { ...spot, coverUrl: images[0].url, images };
});

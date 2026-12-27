// 景点列表页（add-mock-spot-list tasks 2.4）：mock 先行，RSC 直接把 15 条假数据交给客户端组件。
// 与 /attractions 并存，不接后端/BFF；将来替换数据源时本页挂载点不变。
import { SpotList } from "../../components/SpotList";
import { mockSpots } from "../../lib/mockSpots";
import styles from "./spots.module.css";

export const metadata = { title: "Spots · WanderChina" };

export default function SpotsPage() {
  return (
    <main className={styles.page}>
      <SpotList spots={mockSpots} />
    </main>
  );
}

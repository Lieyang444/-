-- add-attraction-relations（D8）：dev 种子——34 篇 description 短导语 + V6 种子帖 ↔ 景点互挂。
-- 位置隔离同 V4/V10/V17：db/seed 仅 dev profile 应用，test profile 钉回仅 migration。
-- **撇号一律 '' 转义**（V17 事故登记：'Xi'an 未转义在 dev 库炸裂 flyway V17 success=0）。
-- 导语 ≤300 码点（R6）；互挂 12 条走 PUT 整组替换同语义的形状（sortOrder 每景点 0 起连续，
-- createdAt=挂链时刻，帖侧 home R5 投影按它倒序）——d04/d12 各挂两景点，钉"多对多"不是宣传词。

-- ===== description（34 篇，人工整理，V10 transport 回填同法） =====
UPDATE attractions SET description = 'The imperial palace for five centuries, now the Palace Museum: a one-way route through vast halls and gardens. Closed Mondays; booked tickets are passport-linked and sell out a week ahead.' WHERE id = 'a0000000-0000-4000-8000-000000000001';
UPDATE attractions SET description = 'The Ming and Qing emperors'' ritual park, anchored by the round Hall of Prayer for Good Harvests. Open daily; the combined ticket is the one that gets you inside the walled halls.' WHERE id = 'a0000000-0000-4000-8000-000000000002';
UPDATE attractions SET description = 'The imperial lake-and-hill garden: Long Gallery, Kunming Lake, boat shuttles and the hill-top Tower of Buddhist Incense. Plan half a day; interior halls cost extra on top of the garden ticket.' WHERE id = 'a0000000-0000-4000-8000-000000000003';
UPDATE attractions SET description = 'The most restored and most visited wall section, about 70 minutes out by direct train. Arrive before 8:30, take the north side for steeper climbs and thinner crowds.' WHERE id = 'a0000000-0000-4000-8000-000000000004';
UPDATE attractions SET description = 'A free-open art zone of old factory blocks: galleries, bookshops and coffee. Most galleries close Mondays; paid shows run 50-150 CNY at the door.' WHERE id = 'a0000000-0000-4000-8000-000000000005';
UPDATE attractions SET description = 'The free Puxi promenade of 1920s bank facades facing the Pudong skyline. Classic light-up shots start around 19:00; local ferries double as the cheap river crossing.' WHERE id = 'a0000000-0000-4000-8000-000000000006';
UPDATE attractions SET description = 'A Ming-dynasty classical garden of rockeries and pavilions, ringed by snack bazaars. Go at opening or after 15:00; the garden ticket excludes some hall interiors.' WHERE id = 'a0000000-0000-4000-8000-000000000007';
UPDATE attractions SET description = 'Date-based tickets sell out days ahead and queue passes go fast in the app. Rope-drop the headline coasters first; the evening fireworks justify staying past 20:00.' WHERE id = 'a0000000-0000-4000-8000-000000000008';
UPDATE attractions SET description = 'The 263m sightseeing deck is the ticket worth buying; the lower sphere museums add little. Book an after-18:30 slot to watch the Bund light up from the Pudong side.' WHERE id = 'a0000000-0000-4000-8000-000000000009';
UPDATE attractions SET description = 'Free entry, closed Mondays; the bronze and ceramics halls are the world-class draw. Special exhibits are ticketed separately at the door, cash or QR.' WHERE id = 'a0000000-0000-4000-8000-000000000010';
UPDATE attractions SET description = 'The First Emperor''s clay army in three pits, Pit 1 the icon. Go at opening or an hour before closing; midday tour buses bury the viewing rails.' WHERE id = 'a0000000-0000-4000-8000-000000000011';
UPDATE attractions SET description = 'The most complete city wall in China: a 14km walk or bike loop along the top. Rentals hold a cash deposit; a sunset lap beats the midday heat.' WHERE id = 'a0000000-0000-4000-8000-000000000012';
UPDATE attractions SET description = 'Snack streets that genuinely wake after 18:00. Dapiyuan is the main drag; the side lanes carry the better value and fewer staged photo props.' WHERE id = 'a0000000-0000-4000-8000-000000000013';
UPDATE attractions SET description = 'Tang-dynasty pagoda inside a free park; climbing the pagoda itself costs extra. The North Square music-fountain show runs nightly and is the free headline act.' WHERE id = 'a0000000-0000-4000-8000-000000000014';
UPDATE attractions SET description = 'Online booking is mandatory and morning slots sell out; pandas are actually active before 10:00. The nursery building is the reliable sighting.' WHERE id = 'a0000000-0000-4000-8000-000000000015';
UPDATE attractions SET description = 'Lantern-lit snack and craft street beside the Wuhou shrine, coming alive around 17:00. Prices are tourist-set — go for the atmosphere, not the bargains.' WHERE id = 'a0000000-0000-4000-8000-000000000016';
UPDATE attractions SET description = 'The poet Du Fu''s garden-recreation: bamboo groves, museum halls and the thatched study itself. The quietest major site in Chengdu on weekday mornings.' WHERE id = 'a0000000-0000-4000-8000-000000000017';
UPDATE attractions SET description = 'Front mountain: a paved Taoist temple walk of 3-4 hours round trip. Back mountain is the hikers'' half-day; the cable car only saves the first hour.' WHERE id = 'a0000000-0000-4000-8000-000000000018';
UPDATE attractions SET description = 'The stilted-block night glow is the whole point — shot from Qiansimen Bridge, not from inside. Inside is eleven floors of shops; elevators crawl after dark.' WHERE id = 'a0000000-0000-4000-8000-000000000019';
UPDATE attractions SET description = 'A five-minute cable car crossing of the river, still a working commuter route. Buy the one-way ticket, ride across, and come back for the view.' WHERE id = 'a0000000-0000-4000-8000-000000000020';
UPDATE attractions SET description = 'The Liberation Monument ringed by mall blocks and street-food stalls. It means something at night when the towers light; daytime is just shopping.' WHERE id = 'a0000000-0000-4000-8000-000000000021';
UPDATE attractions SET description = 'The Sichuan Fine Arts Institute''s mural-clad museum block, free with an online reservation. Contemporary shows rotate fast; weekends draw photo crowds.' WHERE id = 'a0000000-0000-4000-8000-000000000022';
UPDATE attractions SET description = 'Free to wander the causeways and willow banks; lake buses and ferry hops bridge the long gaps. Dawn beats every sunset for an empty-bridge photo.' WHERE id = 'a0000000-0000-4000-8000-000000000023';
UPDATE attractions SET description = 'One of China''s richest Buddhist temples — arrive before 8:00 to beat the incense crowds. The Feilai Feng stone-carving hill is included but separately gated.' WHERE id = 'a0000000-0000-4000-8000-000000000024';
UPDATE attractions SET description = 'An urban wetland of reed channels and quiet water lanes; the shuttle boat is included and worth it. The late-autumn reed weeks are photographer season.' WHERE id = 'a0000000-0000-4000-8000-000000000025';
UPDATE attractions SET description = 'A restored Song-street facade of snack stalls and souvenir shops. Fine for one pass; the real old town hides in the alleys branching off it.' WHERE id = 'a0000000-0000-4000-8000-000000000026';
UPDATE attractions SET description = 'The 450m observation deck only pays off on a clear evening; haze erases the city below. Book the deck slot online rather than the base plaza ticket.' WHERE id = 'a0000000-0000-4000-8000-000000000027';
UPDATE attractions SET description = 'Guangzhou''s best-preserved clan hall: wood carvings, brick reliefs and ceramic roof ridges. Ten minutes of staring per courtyard is plenty — then move on.' WHERE id = 'a0000000-0000-4000-8000-000000000028';
UPDATE attractions SET description = 'A former concession island of old consulates and banyan-shaded boulevards. Free, quiet before 9:00, and the best architecture walk in the city.' WHERE id = 'a0000000-0000-4000-8000-000000000029';
UPDATE attractions SET description = 'The city''s green lung, up by cable car or a long stair walk. The summit haze is thickest at midday; the sunset run back down is the move.' WHERE id = 'a0000000-0000-4000-8000-000000000030';
UPDATE attractions SET description = 'A miniature-landmark theme park; the night pass covers the evening shows and fireworks. Daytime is hot and hollow — arrive after 16:00.' WHERE id = 'a0000000-0000-4000-8000-000000000031';
UPDATE attractions SET description = '13km of seaside cycling path along the bay; winter brings flocks of migrating shorebirds. Ride westbound at sunset for the Hong Kong hills in frame.' WHERE id = 'a0000000-0000-4000-8000-000000000032';
UPDATE attractions SET description = 'A free public beach with paid shower lockers; weekend entry needs the booking app. Weekday mornings are near-empty, summer weekends are a sardine run.' WHERE id = 'a0000000-0000-4000-8000-000000000033';
UPDATE attractions SET description = 'The ''hardware Silicon Valley'' electronics sprawl: component floors, repair lanes and phone markets. Bargaining is assumed; receipts are not automatic.' WHERE id = 'a0000000-0000-4000-8000-000000000034';

-- ===== 景点↔帖子互挂（12 条，sortOrder 每景点 0 起连续） =====
-- 帖侧 home R5 投影按 createdAt DESC：d04 见 [豫园, 外滩]、d12 见 [回民街, 西安城墙]。
INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt) VALUES
  ('a0000000-0000-4000-8000-000000000001','d0000000-0000-4000-8000-000000000006',0,'2026-12-24 05:11:00.000'),
  ('a0000000-0000-4000-8000-000000000001','d0000000-0000-4000-8000-000000000002',1,'2026-12-24 05:01:00.000'),
  ('a0000000-0000-4000-8000-000000000004','d0000000-0000-4000-8000-000000000005',0,'2026-12-24 05:12:00.000'),
  ('a0000000-0000-4000-8000-000000000004','d0000000-0000-4000-8000-000000000009',1,'2026-12-24 05:02:00.000'),
  ('a0000000-0000-4000-8000-000000000006','d0000000-0000-4000-8000-000000000004',0,'2026-12-24 05:03:00.000'),
  ('a0000000-0000-4000-8000-000000000007','d0000000-0000-4000-8000-000000000004',0,'2026-12-24 05:04:00.000'),
  ('a0000000-0000-4000-8000-000000000008','d0000000-0000-4000-8000-000000000001',0,'2026-12-24 05:05:00.000'),
  ('a0000000-0000-4000-8000-000000000011','d0000000-0000-4000-8000-000000000011',0,'2026-12-24 05:13:00.000'),
  ('a0000000-0000-4000-8000-000000000011','d0000000-0000-4000-8000-000000000003',1,'2026-12-24 05:06:00.000'),
  ('a0000000-0000-4000-8000-000000000012','d0000000-0000-4000-8000-000000000012',0,'2026-12-24 05:07:00.000'),
  ('a0000000-0000-4000-8000-000000000013','d0000000-0000-4000-8000-000000000012',0,'2026-12-24 05:08:00.000'),
  ('a0000000-0000-4000-8000-000000000015','d0000000-0000-4000-8000-000000000008',0,'2026-12-24 05:09:00.000');

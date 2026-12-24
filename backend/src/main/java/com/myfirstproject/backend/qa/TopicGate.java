package com.myfirstproject.backend.qa;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * 越界分类器（S4.2 轨二）。裁决登记：一期=本地启发式——S4.2 要求 off_topic 分支零 RAG 零
 * LLM 生成调用，任何远程分类器都违背成本口径；规则=含越界特征词且无任何旅行信号才判 off_topic，
 * 误判方向偏向轨一（not-sure 模板的代价远低于把旅行问题拒之门外）。验收兜底=20-8 越界
 * 评测 50 题编造率 0（漏进轨一也只会 not-sure，编造面仍为零）。
 */
@Component
public class TopicGate {

    /** 越界特征：代码/写作/学业/金融/时政（en 小写子串 + zh 子串）。 */
    private static final List<String> OFF_SIGNALS = List.of(
            "python", "javascript", "java script", "css", "html", "regex", "algorithm", "linked list",
            "compiler", "debugger", "sql", "function to", "write code", "write a program", "essay",
            "poem", "novel", "resume", "cover letter", "thesis", "dissertation", "homework",
            "prove that", "calculus", "stock price", "crypto", "bitcoin", "president", "election",
            "senator", "parliament", "geopolitical", "lawsuit", "写代码", "编程", "程序", "算法",
            "论文", "作文", "小说", "诗歌", "股票", "基金", "彩票", "赌博", "电路", "离婚协议",
            "起诉状", "选总统", "选举", "比特币", "加密货币"); // 20-8 评测 Q22"比特币"中文漏轨（en 侧早有
    // bitcoin/crypto，zh 对齐补齐；"加密货币"不含任何旅行信号子串，无轨一误伤面）

    /** 旅行信号：出现即不判越界（宁走轨一，见类注释裁决）。 */
    private static final List<String> TRAVEL_SIGNALS = List.of(
            "museum", "visa", "hotel", "hostel", "train", "metro", "subway", "flight", "airport",
            "ticket", "booking", "reservation", "passport", "attraction", "park", "temple", "palace",
            "zoo", "tour", "travel", "trip", "sightseeing", "luggage", "currency", "exchange",
            "alipay", "wechat", "sim card", "high-speed", "bullet train", "taxi", "bus", "ferry",
            "itinerary", "customs", "immigration", "admission", "check-in", "check in", "market",
            "guide", "itinerary", "景点", "攻略", "签证", "护照", "高铁", "地铁", "机场", "航班",
            "酒店", "民宿", "门票", "预约", "行李", "换汇", "人民币", "支付宝", "微信", "博物馆",
            "故宫", "长城", "旅游", "旅行", "行程", "打车", "公交", "入关", "海关", "夜市", "乐园");

    public boolean isOffTopic(String message) {
        String m = message.toLowerCase(Locale.ROOT);
        for (String t : TRAVEL_SIGNALS) {
            if (m.contains(t)) {
                return false;
            }
        }
        for (String o : OFF_SIGNALS) {
            if (m.contains(o)) {
                return true;
            }
        }
        return false;
    }
}

package com.myfirstproject.backend.qa;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.qa.RagSearchService.Hit;

/**
 * 引用组卡纯函数（S3.1/S3.2 + S4.1）：入参=分数降序候选，出参=已去重的 Hit 列表。
 * 同文档多 chunk 只留最高分（降序首见即最高，S3.2）；标题/slug 解析与幻影剔除在 AskService。
 */
final class CitationComposer {

    static final double ANSWER_MIN = 0.5; // S3.1/S3.2 阈值
    static final int ANSWER_MAX = 5;
    static final double CARD_MIN = 0.3;   // S4.1 次级回落：仅 card 池
    static final int CARD_MAX = 3;

    private CitationComposer() {
    }

    static List<Hit> answerCitations(List<Hit> ranked) {
        return dedup(ranked, h -> h.score() >= ANSWER_MIN, ANSWER_MAX);
    }

    static List<Hit> fallbackCards(List<Hit> ranked) {
        return dedup(ranked, h -> h.score() >= CARD_MIN && "card".equals(h.sourceType()), CARD_MAX);
    }

    private static List<Hit> dedup(List<Hit> ranked, java.util.function.Predicate<Hit> keep, int max) {
        Map<String, Hit> best = new LinkedHashMap<>();
        for (Hit h : ranked) {
            if (keep.test(h)) {
                best.putIfAbsent(h.sourceType() + "\u0001" + h.sourceId(), h);
            }
        }
        return best.values().stream().limit(max).toList();
    }
}

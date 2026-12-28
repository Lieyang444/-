package com.myfirstproject.backend.search;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** search R2/tasks 1.1：关键词二元组覆盖纯函数与 matchedBy 命名判定。 */
class SearchServiceKeywordTest {

    @Test
    @DisplayName("0 命中 ⇒ keywordScore=0")
    void zeroHit() {
        assertThat(SearchService.keywordScore("故宫门票", "黄山日出")).isEqualTo(0.0);
    }

    @Test
    @DisplayName("0.5 边界：2 个二元组命中 1 个 ⇒ 恰 0.5")
    void halfBoundary() {
        assertThat(SearchService.keywordScore("故宫", "故宫博物院")).isCloseTo(0.5, within(1e-9));
    }

    @Test
    @DisplayName("全命中 ⇒ 1")
    void fullCoverage() {
        assertThat(SearchService.keywordScore("故宫门票", "故宫门票预约")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("4 码点 3 二元组仅命中 1 个 ⇒ 1/3 < 0.5")
    void partialBelowHalf() {
        assertThat(SearchService.keywordScore("故宫门票", "故宫博物院")).isCloseTo(1.0 / 3.0, within(1e-9));
    }

    @Test
    @DisplayName("单码点查询命中 ⇒ 1；不含 ⇒ 0")
    void singleCodePoint() {
        assertThat(SearchService.keywordScore("塔", "灯塔")).isEqualTo(1.0);
        assertThat(SearchService.keywordScore("桥", "灯塔")).isEqualTo(0.0);
    }

    @Test
    @DisplayName("大小写无关（双方同口径）")
    void caseInsensitive() {
        assertThat(SearchService.keywordScore("Museum", "the MUSEUM guide")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("matchType：both/vector/keyword 与 0.5 边界")
    void matchTypeThresholds() {
        assertThat(SearchService.matchType(0.5, 0.5)).isEqualTo("both");
        assertThat(SearchService.matchType(0.6, 0.4)).isEqualTo("vector");
        assertThat(SearchService.matchType(0.4, 0.5)).isEqualTo("keyword");
        // 两腿均低于门槛但 fused>0：按较大贡献腿命名（门槛只用于有效腿命名）
        assertThat(SearchService.matchType(0.3, 0.0)).isEqualTo("vector");
        assertThat(SearchService.matchType(0.0, 0.3)).isEqualTo("keyword");
        // 向量腿降级为 0 时不得标 vector（R4）
        assertThat(SearchService.matchType(0.0, 1.0)).isEqualTo("keyword");
        assertThat(SearchService.matchType(0.0, 0.0)).isEqualTo("keyword");
    }
}

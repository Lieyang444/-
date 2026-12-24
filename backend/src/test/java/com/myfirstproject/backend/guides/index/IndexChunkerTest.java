package com.myfirstproject.backend.guides.index;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S7.1 切块参数：目标 800 码点、重叠 100、标题边界优先（码点口径含 CJK/emoji）。
 */
class IndexChunkerTest {

    private static int cp(String s) {
        return s.codePointCount(0, s.length());
    }

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    @Test
    void shortDocumentIsSingleChunkPreservingHeadings() {
        String md = "# Intro\n\npara\n\n## Details\n\nclose";
        List<String> chunks = Chunker.chunks(md);
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).startsWith("# Intro").contains("## Details");
    }

    @Test
    void sectionsPackUntilTargetWithoutSplittingHeadings() {
        // 每节 ~300 码点 → 贪心拼合至 ≤800：3 节 2 块
        StringBuilder md = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            md.append("# H").append(i).append("\n\n").append(repeat('a', 300)).append("\n\n");
        }
        List<String> chunks = Chunker.chunks(md.toString());
        assertThat(chunks).hasSize(2);
        assertThat(chunks).allSatisfy(c -> assertThat(cp(c)).isLessThanOrEqualTo(Chunker.TARGET));
        // 标题边界优先：任何块不从节中间开始
        assertThat(chunks).allSatisfy(c -> assertThat(c).startsWith("# H"));
    }

    @Test
    void oversizedSectionSlidesWithExactly100CodepointOverlap() {
        String md = "# Long\n\n" + repeat('字', 1700);   // 节长 8+1700=1708 码点（标题行随节滑窗）
        List<String> chunks = Chunker.chunks(md);
        // 滑窗 [0,800) [700,1500) [1400,1708)
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0)).startsWith("# Long");
        assertThat(cp(chunks.get(0))).isEqualTo(800);
        assertThat(cp(chunks.get(1))).isEqualTo(800);
        assertThat(cp(chunks.get(2))).isEqualTo(308);
        // 相邻窗重叠恰好 100 码点：前一窗尾部 == 后一窗头部（全 BMP，码点偏移==字符偏移）
        assertThat(chunks.get(0).substring(chunks.get(0).length() - 100)).isEqualTo(chunks.get(1).substring(0, 100));
        assertThat(chunks.get(1).substring(chunks.get(1).length() - 100)).isEqualTo(chunks.get(2).substring(0, 100));
    }

    @Test
    void supplementaryPlaneCharsSplitOnCodepoints() {
        String md = "\uD83D\uDE00".repeat(900);   // 每枚 emoji 占 2 个 UTF-16 单位
        List<String> chunks = Chunker.chunks(md);
        assertThat(chunks).hasSize(2);
        assertThat(cp(chunks.get(0))).isEqualTo(800);
        assertThat(cp(chunks.get(1))).isEqualTo(200);   // 700..900，重叠 100
        // 无劈叉代理对：每块字符数恰为码点数 2 倍（全部成对）
        assertThat(chunks).allSatisfy(c ->
                assertThat(c.length()).isEqualTo(c.codePointCount(0, c.length()) * 2));
    }

    @Test
    void blankAndNullProduceNoChunks() {
        assertThat(Chunker.chunks(null)).isEmpty();
        assertThat(Chunker.chunks("   \n\t ")).isEmpty();
    }
}

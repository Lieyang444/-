package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-ai-assistant tasks 1.2（首日验证，非验收卡点——防量级退化的宽界回归护栏）。
 * 400 chunk × 1536 维（一期 OpenAI 兼容 embedding 典型维度）真库真数据：
 * 一次装载（= SimpleVectorStore 语义：内存快照，版本变更才重建）+ 21 次查询计时。
 * 裁决①口径"暴力检索 <10ms"以打印报告为准；CI 断言留 5 倍共享机余量。
 * 同日已实测本机 MySQL 8.4.9 无 VECTOR 类型/函数（1064/1305），JSON+应用层余弦为一期唯一选项。
 */
class VectorSearchBenchmarkTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final int CHUNKS = 400;
    private static final int DIM = 1536;

    record Chunk(String sourceType, String sourceId, float[] vec) {
    }

    private static float[] unitVector(Random rnd) {
        float[] v = new float[DIM];
        double norm = 0;
        for (int i = 0; i < DIM; i++) {
            v[i] = (float) rnd.nextGaussian();
            norm += v[i] * v[i];
        }
        norm = Math.sqrt(norm);
        for (int i = 0; i < DIM; i++) {
            v[i] /= (float) norm;
        }
        return v;
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot; // 单位化向量：点积即余弦
    }

    @Test
    void bruteForceTopKOver400ChunksStaysInMsBudget() throws Exception {
        // ---- 真库播种：400 chunk / 40 文档（每文档 10 chunk，同 guides 切块口径）----
        Random rnd = new Random(42); // 固定种子：跨机器可复现
        List<String> docIds = new ArrayList<>();
        for (int d = 0; d < CHUNKS / 10; d++) {
            docIds.add(UUID.randomUUID().toString());
        }
        long seedStart = System.nanoTime();
        for (int c = 0; c < CHUNKS; c++) {
            float[] v = unitVector(rnd);
            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < DIM; i++) {
                if (i > 0) {
                    json.append(',');
                }
                json.append(v[i]);
            }
            jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                            + " dimension, indexVersion) VALUES (?, ?, ?, ?, ?, ?, 1)",
                    c % 4 == 3 ? "card" : "guide", docIds.get(c / 10), c % 10, "chunk-" + c,
                    json.append(']').toString(), DIM);
        }
        long seedMs = (System.nanoTime() - seedStart) / 1_000_000;

        // ---- 一次装载（版本快照重建成本，随发布频率低频发生）----
        long loadStart = System.nanoTime();
        List<Chunk> snapshot = new ArrayList<>();
        jdbc.query("SELECT sourceType, sourceId, embedding FROM doc_embeddings WHERE indexVersion = 1", rs -> {
            JsonNode vec = OM.readTree(rs.getString("embedding"));
            float[] v = new float[vec.size()];
            for (int i = 0; i < v.length; i++) {
                v[i] = (float) vec.get(i).asDouble();
            }
            snapshot.add(new Chunk(rs.getString("sourceType"), rs.getString("sourceId"), v));
        });
        long loadMs = (System.nanoTime() - loadStart) / 1_000_000;
        assertThat(snapshot).hasSize(CHUNKS);

        // ---- 查询计时：预热 1 + 采样 21，topK=5 全量暴力 ----
        float[] query = unitVector(new Random(7));
        long[] timesNs = new long[22];
        int[] topIdx = new int[5];
        for (int round = 0; round < 22; round++) {
            long t0 = System.nanoTime();
            double[] scores = new double[snapshot.size()];
            for (int i = 0; i < scores.length; i++) {
                scores[i] = cosine(query, snapshot.get(i).vec());
            }
            boolean[] used = new boolean[scores.length];
            for (int k = 0; k < 5; k++) { // K 趟线性扫描即 topK（K=5，免全量排序）
                int best = -1;
                for (int i = 0; i < scores.length; i++) {
                    if (!used[i] && (best < 0 || scores[i] > scores[best])) {
                        best = i;
                    }
                }
                used[best] = true;
                topIdx[k] = best;
            }
            timesNs[round] = System.nanoTime() - t0;
        }
        assertThat(topIdx).doesNotContain(-1);
        long[] samples = Arrays.copyOfRange(timesNs, 1, timesNs.length); // 去预热
        Arrays.sort(samples);
        double p50 = samples[samples.length / 2] / 1e6;
        double p95 = samples[(int) (samples.length * 0.95)] / 1e6;
        System.out.printf("[vector-bench] chunks=%d dim=%d seedMs=%d loadMs=%d queryP50=%.3fms queryP95=%.3fms%n",
                CHUNKS, DIM, seedMs, loadMs, p50, p95);

        // CI 回归护栏：裁决①目标 <10ms，取 5 倍共享机余量防抖动误报（真实预算见打印报告）
        assertThat(p95).isLessThan(50.0);
    }
}

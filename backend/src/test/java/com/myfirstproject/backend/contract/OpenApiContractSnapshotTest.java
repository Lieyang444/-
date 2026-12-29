package com.myfirstproject.backend.contract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * api-contract R3：整体形状由<b>已提交快照</b>守住（specs/api-contract S3.1/S3.2）。
 *
 * 存在的理由：单个端点的测试只能证明"它自己没变"，证明不了"没有别的东西被顺手放出来"。
 * R8 响应白名单这类安全边界，缺的正是一道覆盖整个响应面的门——假登出事故之后这条尤其实在。
 *
 * 两个设计点决定它能不能长期用：
 * <ul>
 * <li><b>规范化</b>：丢 {@code servers} 与 {@code info.version}、对象键排序。不这么做，开发者本机
 *     换个 SERVER_PORT 就假红（S3.2），一门常假红的门三天后就被人在 CI 里关掉了。</li>
 * <li><b>失败报差集</b>：只报新增/消失/变化的具体路径，不整篇 diff 堆叠。报"paths./api/v1/auth.me
 *     .get...properties.email"这种一行，人才看得过来，也才谈得上"这个字段该不该放出来"。</li>
 * </ul>
 *
 * 重生成必须显式开关：{@code mvn test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true}。
 * <b>重生成前人工核对新增字段是否都在 R8 响应白名单内</b>——把白名单外的字段钉进快照，等于批准一次泄漏。
 */
class OpenApiContractSnapshotTest extends AbstractIntegrationTest {

    static final String UPDATE_FLAG = "openapi.snapshot.update";
    private static final int MAX_DIFF_LINES = 60;
    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    @Test
    void s3_1_committedSnapshotMatchesLiveContract() throws Exception {
        JsonNode live = canonicalize(json(send("GET", "/v3/api-docs").body()));
        int paths = live.path("paths").propertyNames().size();
        int operations = countOperations(live);
        // 0.2 取证基线：文档面 = 自动导出的端点数，漏面在这里第一个暴露
        System.out.println("[openapi-contract] paths=" + paths + " operations=" + operations);

        Path snapshot = snapshotPath();
        if (Boolean.getBoolean(UPDATE_FLAG)) {
            Files.createDirectories(snapshot.getParent());
            // 行尾必须确定化：Jackson 的 DefaultPrettyPrinter 用 System.lineSeparator()，而
            // .gitattributes 已把本快照定为 -text（§0.1 缺陷④：按字节入库）⇒ 在 Windows 上重生成
            // 会把整份 7.4k 行 blob 翻成 CRLF，把真实契约变化（本次 +85 行）淹成整文件 diff。
            String json = OM.writerWithDefaultPrettyPrinter().writeValueAsString(live)
                    .replace("\r\n", "\n").replace("\r", "\n");
            Files.writeString(snapshot, json, StandardCharsets.UTF_8);
            System.out.println("[openapi-contract] 快照已重生成（提交前必须人工核对 R8 白名单）: " + snapshot);
            return;
        }
        assertThat(Files.exists(snapshot)).as("缺契约快照，先跑 mvn test -Dtest=%s -D%s=true 生成",
                "OpenApiContractSnapshotTest", UPDATE_FLAG).isTrue();

        JsonNode committed = canonicalize(OM.readTree(Files.readString(snapshot, StandardCharsets.UTF_8)));
        List<String> diff = diff(committed, live);
        if (!diff.isEmpty()) {
            fail("契约与已提交快照不一致（" + diff.size() + " 处）：\n  "
                    + String.join("\n  ", diff.subList(0, Math.min(diff.size(), MAX_DIFF_LINES)))
                    + (diff.size() > MAX_DIFF_LINES ? "\n  ...(共 " + diff.size() + " 处)" : "")
                    + "\n确认这些变化都属于 R8 响应白名单后，用 -D" + UPDATE_FLAG + "=true 重生成快照。");
        }
    }

    /** S3.2 规范化本身要能被直接验证：环境相关字段必须已经被丢掉，否则换端口/版本必然假红。 */
    @Test
    void s3_2_environmentDependentFieldsAreNormalizedAway() throws Exception {
        JsonNode raw = json(send("GET", "/v3/api-docs").body());
        assertThat(raw.path("servers")).isNotEmpty();     // 原文里确有 servers（ RANDOM_PORT 每次都变）
        assertThat(raw.path("info").path("version").asString()).isNotBlank();
        JsonNode canonical = canonicalize(raw);
        assertThat(canonical.path("servers").isMissingNode()).isTrue();
        assertThat(canonical.path("info").path("version").isMissingNode()).isTrue();
    }

    // ---------- 规范化 / 差集 ----------

    /** 丢 servers 与 info.version，并把对象键排序（键序由 springdoc 内部决定，不该进契约）。 */
    static JsonNode canonicalize(JsonNode node) {
        // 注意：Jackson 3 的 ObjectNode.remove(String) 返回**被删掉的节点**（Jackson 2 返回自身），
        // 拿它的返回值当"删除后的文档"会得到一个 servers 数组——第一次跑就把快照写成了那样。
        if (node instanceof ObjectNode doc) {
            doc.remove("servers");
            if (doc.path("info") instanceof ObjectNode info) {
                info.remove("version");
                if (info.isEmpty()) {
                    doc.remove("info");
                }
            }
        }
        return sortKeys(node);
    }

    private static JsonNode sortKeys(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            ObjectNode out = NODES.objectNode();
            new TreeMap<String, JsonNode>(toMap(obj)).forEach((k, v) -> out.set(k, sortKeys(v)));
            return out;
        }
        if (node instanceof ArrayNode arr) {
            ArrayNode out = NODES.arrayNode();
            arr.forEach(e -> out.add(sortKeys(e)));
            return out;
        }
        return node;
    }

    private static Map<String, JsonNode> toMap(ObjectNode obj) {
        Map<String, JsonNode> m = new TreeMap<>();
        obj.properties().forEach(e -> m.put(e.getKey(), e.getValue()));
        return m;
    }

    private static int countOperations(JsonNode doc) {
        int n = 0;
        for (Map.Entry<String, JsonNode> pathItem : doc.path("paths").properties()) {
            n += pathItem.getValue().propertyNames().size();
        }
        return n;
    }

    /** 差集：把文档摊平成 路径 → 值，比较新增/消失/变化三类，逐条可指认。 */
    static List<String> diff(JsonNode committed, JsonNode live) {
        Map<String, String> before = new TreeMap<>();
        Map<String, String> after = new TreeMap<>();
        flatten("", committed, before);
        flatten("", live, after);
        List<String> out = new ArrayList<>();
        after.forEach((k, v) -> {
            if (!before.containsKey(k)) {
                out.add("新增 " + k + " = " + v);
            } else if (!before.get(k).equals(v)) {
                out.add("变化 " + k + ": " + before.get(k) + " → " + v);
            }
        });
        before.keySet().stream().filter(k -> !after.containsKey(k)).sorted()
                .forEach(k -> out.add("消失 " + k + " (曾为 " + before.get(k) + ")"));
        return out;
    }

    private static void flatten(String prefix, JsonNode node, Map<String, String> sink) {
        if (node instanceof ObjectNode obj) {
            if (obj.isEmpty()) {
                sink.put(prefix.isEmpty() ? "$" : prefix, "{}");
            }
            obj.properties().forEach(e -> flatten(prefix + "." + quote(e.getKey()), e.getValue(), sink));
        } else if (node instanceof ArrayNode arr) {
            if (arr.isEmpty()) {
                sink.put(prefix, "[]");
            }
            for (int i = 0; i < arr.size(); i++) {
                flatten(prefix + "[" + i + "]", arr.get(i), sink);
            }
        } else {
            sink.put(prefix.isEmpty() ? "$" : prefix, node.asString());
        }
    }

    private static String quote(String key) {
        return key.indexOf('.') < 0 && key.indexOf(' ') < 0 ? key : "\"" + key + "\"";
    }

    /**
     * 快照放测试资源里随实现一起提交；更新走显式开关，不靠手抄。
     * basedir 由 surefire 给出（= backend/），从仓库根跑 mvn 时退到 backend/ 下找——
     * 判据用"资源目录存在"，别用文件的父目录（生成前 openapi/ 还不存在，会一路退到错误位置）。
     */
    private static Path snapshotPath() {
        Path base = Path.of(System.getProperty("basedir", System.getProperty("user.dir")));
        Path fromModule = base.resolve("src/test/resources/openapi/contract.snapshot.json");
        return Files.isDirectory(base.resolve("src/test/resources")) ? fromModule
                : base.resolve("backend/src/test/resources/openapi/contract.snapshot.json");
    }
}

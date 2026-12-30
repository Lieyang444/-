package com.myfirstproject.backend.config;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 接口面文档的形状校正（specs/api-contract R1/R2）。
 *
 * 端点、schema、查询参数、Bean Validation 约束都由 springdoc 从 controller 层自动导出——仓库里
 * 不存在第二份接口清单。这里只补自动导出<b>结构上推不出来</b>的三件事实，且都是"整类端点"的规则，
 * 不是逐个端点手写描述：
 *
 * <ol>
 * <li><b>凭据</b>：只声明 HTTP bearer 方案，且只挂在真正要凭据的 operation 上。匿名集直接问
 *     {@link SecurityConfig#isAnonymous}（与过滤链同一份清单）——否则文档要么宣称 /auth/register
 *     也得带 token，要么宣称受保护端点不用带，两种都是假。绝不声明 cookie/apiKey 方案：后端在
 *     {@code /api/v1/**} 拒收 Cookie（CredentialPolicyFilter），at/rt 的 Cookie 语义只属于 BFF。</li>
 * <li><b>写门</b>：{@code /api/v1/**} 的写方法统一挂 required 请求头 {@code x-bff-client}。必须是
 *     参数级声明——写在某个端点的描述文字里，等于其余写端点照文档调用一律 403，看着像后端故障。</li>
 * <li><b>错误封套</b>：非 2xx 一律 {@code $ref} 到共享的 {@code ApiError} 组件（controller 自己声明的
 *     错误响应也改写过去），{@code code} 取值域指向 specs/error-codes.md，不内嵌会漂移的错误码副本。</li>
 * </ol>
 *
 * SSE 事件协议的事实源是 specs/qa，文档只指向它（见 AskController 的 {@code @Operation}），不内嵌第二份事件定义。
 *
 * <p><b>这份文档能守什么、守不住什么</b>（实现期实测，别误会成字段级契约）：处理层普遍收
 * {@code @RequestBody String}、返 {@code Map<String,Object>}，springdoc 推不出字段级 schema，所以文档面
 * 守的是<b>端点/方法/路径与查询参数/状态码/凭据/写门/封套</b>这一层（由契约快照守整体漂移）；
 * <b>响应字段白名单</b>由 {@code ResponseShapeWhitelistTest} 用实际响应的精确键集守。字段要变，必须连
 * 那个断言一起改——这就是"有人批准过"的凭据。
 */
@Configuration
public class OpenApiConfig {

    static final String BEARER_SCHEME = "bearerAccessJwt";
    static final String API_ERROR_SCHEMA = "ApiError";
    static final String BFF_CLIENT_HEADER = "x-bff-client";
    // add-spot-ranking-page-and-api：公开排行榜 /api/spots/ranking 也须走同一套响应形状校正与 429 申报
    private static final String API_PREFIX = "/api/";

    /** swagger-models 3.0 只给 readOperationsMap()，写方法自己按 getter 枚举（顺序固定，文档可复现）。 */
    private static final Map<PathItem.HttpMethod, java.util.function.Function<PathItem, Operation>> ACCESSORS =
            orderedAccessors();

    private static Map<PathItem.HttpMethod, java.util.function.Function<PathItem, Operation>> orderedAccessors() {
        Map<PathItem.HttpMethod, java.util.function.Function<PathItem, Operation>> m =
                new EnumMap<>(PathItem.HttpMethod.class);
        m.put(PathItem.HttpMethod.GET, PathItem::getGet);
        m.put(PathItem.HttpMethod.PUT, PathItem::getPut);
        m.put(PathItem.HttpMethod.POST, PathItem::getPost);
        m.put(PathItem.HttpMethod.DELETE, PathItem::getDelete);
        m.put(PathItem.HttpMethod.PATCH, PathItem::getPatch);
        m.put(PathItem.HttpMethod.OPTIONS, PathItem::getOptions);
        m.put(PathItem.HttpMethod.HEAD, PathItem::getHead);
        return m;
    }

    @Bean
    OpenAPI backendOpenApi(@Value("${app.openapi.title}") String title,
                           @Value("${app.openapi.version}") String version,
                           @Value("${app.openapi.description}") String description,
                           @Value("${app.openapi.server-url}") String serverUrl) {
        return new OpenAPI()
                .info(new Info().title(title).version(version).description(description.trim()))
                // servers 由配置给出（契约快照把它规范化掉，换端口不产生假红 —— S3.2）
                .servers(List.of(new Server().url(serverUrl).description("当前实例")))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access token（HS256 JWT）。后端不接受 Cookie 凭据——"
                                + "at/rt 的 Cookie 语义只属于 BFF，见 specs/bff-credentials。")));
    }

    /** 跨端点的形状规则；{@code SPRINGDOC_ENABLED=false} 时 springdoc 不装配文档，这里根本不会被调用。 */
    @Bean
    GlobalOpenApiCustomizer apiContractCustomizer() {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            Components components = openApi.getComponents();
            components.addSchemas(API_ERROR_SCHEMA, errorEnvelope());
            openApi.getPaths().forEach((path, item) -> {
                if (!path.startsWith(API_PREFIX)) {
                    return;   // 校正只针对后端接口面；其余（如 springdoc 自身路径）原样保留
                }
                for (Map.Entry<PathItem.HttpMethod, java.util.function.Function<PathItem, Operation>> a
                        : ACCESSORS.entrySet()) {
                    Operation op = a.getValue().apply(item);
                    if (op != null) {
                        shapeOperation(path, a.getKey(), op, components);
                    }
                }
            });
            pruneUnreferencedSchemas(openApi);
        };
    }

    /**
     * 去掉没被任何 operation 引用、且自身不带字段的组件（典型：{@code StreamingResponseBody} ——
     * handler 的 Java 返回类型名，流式形状校正后就成了没人指的孤儿）。留着既没有信息量，又把实现
     * 细节写进契约面；判据保守（有字段的组件一律不动）。
     */
    private void pruneUnreferencedSchemas(OpenAPI openApi) {
        Components components = openApi.getComponents();
        if (components == null || components.getSchemas() == null || components.getSchemas().isEmpty()) {
            return;
        }
        Set<String> referenced = new LinkedHashSet<>();
        openApi.getPaths().forEach((path, item) -> {
            for (java.util.function.Function<PathItem, Operation> accessor : ACCESSORS.values()) {
                Operation op = accessor.apply(item);
                if (op == null) {
                    continue;
                }
                if (op.getRequestBody() != null) {
                    collectRefs(op.getRequestBody().getContent(), referenced);
                }
                if (op.getResponses() != null) {
                    op.getResponses().forEach((status, response) -> {
                        collectRefs(response.getContent(), referenced);
                        if (response.getHeaders() != null) {
                            response.getHeaders().values().forEach(h -> collectRefs(h.getContent(), referenced));
                        }
                    });
                }
                if (op.getParameters() != null) {
                    op.getParameters().forEach(p -> collectRef(p.getSchema(), referenced));
                }
            }
        });
        Map<String, Schema> kept = new java.util.LinkedHashMap<>();
        components.getSchemas().forEach((name, schema) -> {
            boolean orphan = !referenced.contains(name)
                    && (schema.getProperties() == null || schema.getProperties().isEmpty());
            if (!orphan) {
                kept.put(name, schema);
            }
        });
        components.setSchemas(kept);
    }

    private void collectRefs(Content content, Set<String> out) {
        if (content == null) {
            return;
        }
        content.values().forEach(mediaType -> collectRef(mediaType.getSchema(), out));
    }

    private void collectRef(Schema<?> schema, Set<String> out) {
        if (schema == null) {
            return;
        }
        String ref = schema.get$ref();
        if (ref != null && ref.startsWith(Components.COMPONENTS_SCHEMAS_REF)) {
            out.add(ref.substring(Components.COMPONENTS_SCHEMAS_REF.length()));
        }
        if (schema.getProperties() != null) {
            schema.getProperties().values().forEach(child -> collectRef(child, out));
        }
        collectRef(schema.getItems(), out);
        if (schema.getAdditionalProperties() instanceof Schema<?> extra) {
            collectRef(extra, out);
        }
    }

    private void shapeOperation(String path, PathItem.HttpMethod method, Operation op, Components components) {
        boolean write = switch (method) {
            case POST, PUT, PATCH, DELETE -> true;
            default -> false;
        };
        boolean anonymous = SecurityConfig.isAnonymous(path, method.name());
        if (op.getResponses() == null) {
            op.setResponses(new ApiResponses());
        }

        if (!anonymous) {
            op.addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
        }
        if (write) {
            addBffClientHeader(op);
        }

        // 先校正媒体类型/体形状（签名如实但线上失真），再改写错误封套，最后补齐分支。
        fixStreamingShape(op);
        correctWireShapes(op);
        forceEnvelopeOnErrors(op, components);
        ApiResponses responses = op.getResponses();
        if (op.getRequestBody() != null) {
            putError(responses, "400", "请求体不可用：MALFORMED_JSON / UNKNOWN_FIELD / 字段校验失败（fieldErrors 给字段级原因）。", components);
            // 上传端点先钉专用 413（correctWireShapes 已把 multipart 的 */* 归一成 application/json），
            // 免得通用 JSON 体闸描述盖掉 IMAGE_TOO_LARGE 口径。
            if (path.equals("/api/v1/chat/images")) {
                putError(responses, "413", "上传超限：IMAGE_TOO_LARGE（>10MB 或解码边 >10,000 / 总像素 >40,000,000）；"
                        + "multipart 字段超限走 PAYLOAD_TOO_LARGE。", components);
            } else {
                boolean jsonBody = op.getRequestBody().getContent() != null
                        && op.getRequestBody().getContent().keySet().stream()
                                .anyMatch(k -> k.toLowerCase(java.util.Locale.ROOT).contains("json"));
                if (jsonBody) {
                    putError(responses, "413", "请求体超 64KB：PAYLOAD_TOO_LARGE（全局 JSON 体闸，流式计数含 chunked）。", components);
                }
            }
        }
        // 凭据端点也真的会 401（INVALID_CREDENTIALS / TOKEN_INVALID），但 register 不会——按实况分别挂。
        if (!anonymous || path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/refresh")) {
            putError(responses, "401", "未认证或凭据无效：AUTH_REQUIRED；凭据端点以 INVALID_CREDENTIALS / TOKEN_INVALID 出现。", components);
        }
        if (write) {
            putError(responses, "403", "写门或授权门：缺 x-bff-client → BFF_CLIENT_REQUIRED；admin 侧 operator 白名单外 → ADMIN_FORBIDDEN。", components);
        }
        if (!path.equals("/api/v1/health")) {
            putError(responses, "429", "限流命中 RATE_LIMITED，等待秒数看 Retry-After 响应头。", components);
        }
    }

    /**
     * 写门头（生产口径 {@code REQUIRE_BFF_CLIENT=true}）声明为 required 参数。
     * dev 默认不开这道门，这点写进描述——文档给的是生产形状，但不能让人以为本地少带头就会 403。
     */
    private void addBffClientHeader(Operation op) {
        if (op.getParameters() != null && op.getParameters().stream()
                .anyMatch(p -> BFF_CLIENT_HEADER.equalsIgnoreCase(p.getName()) && "header".equals(p.getIn()))) {
            return;
        }
        op.addParametersItem(new Parameter()
                .in("header")
                .name(BFF_CLIENT_HEADER)
                .required(true)
                .description("固定为 1，由 BFF 转发时附加（架构 §4.1）。生产（REQUIRE_BFF_CLIENT=true）缺失即 "
                        + "403 BFF_CLIENT_REQUIRED；本地 dev 默认关闭这道门（REQUIRE_BFF_CLIENT=false），不带头也放行。")
                .schema(new StringSchema()._enum(List.of("1"))));
    }

    /**
     * 流式端点的 2xx 只可能是 SSE。handler 显式 {@code contentType(text/event-stream)}，
     * {@code produces} 里那个 {@code application/json} 是给"SSE 开启前的失败"用的（那是 4xx，
     * 不是 200）——springdoc 按 {@code produces} 把两种 media type 都挂到 200 上，于是文档宣称
     * "200 可以是 JSON 对象"，这是假陈述。事件帧的字段定义只在 specs/qa，这里不复制。
     */
    private void fixStreamingShape(Operation op) {
        op.getResponses().forEach((status, response) -> {
            Content content = response.getContent();
            if (content == null || !status.startsWith("2") || !content.containsKey("text/event-stream")) {
                return;
            }
            content.remove("application/json");   // 成功恒为 SSE，JSON 封套只属于 4xx 分支
            content.get("text/event-stream").schema(new StringSchema()
                    .description("Server-Sent Events 帧序列（text/event-stream）。帧与字段定义的事实源是"
                            + " openspec/specs/qa，本文档不复制一份（复制就会漂移）。"));
        });
    }

    /**
     * 把"照签名如实导出"的失真校正成"照线上如实"。
     *
     * 本仓库 41 个 handler 里 37 个返回 {@code Map<String,Object>}、12 个收 {@code @RequestBody String}
     * （业务层自己解析才能给出 UNKNOWN_FIELD / MALFORMED_JSON 这种严格语义）。springdoc 按签名导出，
     * 结果是"请求体 = type string"、"响应媒体类型 = 通配" —— 都不线上：跑在网上的确实是
     * JSON 对象。这里改成"自由 JSON 对象 + 指向各能力 spec"，而不是手抄一份字段清单：抄清单就是第二个
     * 事实源，必然漂移（字段级白名单由 ResponseShapeWhitelistTest 用实际响应钉住，那里改字段必须改断言）。
     */
    private void correctWireShapes(Operation op) {
        if (op.getRequestBody() != null) {
            fixJsonContent(op.getRequestBody().getContent());
        }
        op.getResponses().forEach((status, response) -> fixJsonContent(response.getContent()));
    }

    private void fixJsonContent(Content content) {
        if (content == null) {
            return;
        }
        MediaType wildcard = content.remove("*/*");   // 后端只出 JSON，媒体类型写清楚
        if (wildcard != null) {
            content.addMediaType("application/json", wildcard);
        }
        MediaType json = content.get("application/json");
        if (json == null) {
            return;
        }
        if (isStringish(json.getSchema())) {
            json.schema(freeFormJson());
        } else if (isBareObject(json.getSchema())) {
            // Map 返回值导出的就是"裸对象"，读者看不到字段在哪；至少把事实源指过去
            json.getSchema().description(FREE_FORM_DESCRIPTION);
        }
    }

    private static final String FREE_FORM_DESCRIPTION =
            "JSON 对象。字段形状以对应能力 spec 为准（specs/README 索引）；请求体由业务层校验："
                    + "未知字段 400 UNKNOWN_FIELD、坏 JSON 400 MALFORMED_JSON。实际响应键集由后端测试"
                    + "（ResponseShapeWhitelistTest）逐端点精确锁定。";

    private static boolean isBareObject(Schema<?> schema) {
        if (schema == null || schema.get$ref() != null) {
            return false;
        }
        String type = schema.getType();
        return "object".equals(type) && (schema.getProperties() == null || schema.getProperties().isEmpty());
    }

    private static boolean isStringish(Schema<?> schema) {
        if (schema == null) {
            return false;
        }
        String type = schema.getType() != null ? schema.getType()
                : (schema.getTypes() == null || schema.getTypes().isEmpty() ? null : schema.getTypes().iterator().next());
        return "string".equals(type) || "binary".equals(type);
    }

    private static Schema<?> freeFormJson() {
        return new ObjectSchema().description(FREE_FORM_DESCRIPTION).additionalProperties(true);
    }

    /** controller 若自己声明了非 2xx 响应，其 schema 也必须指向共享封套——一致性由结构保证，不靠自觉。 */
    private void forceEnvelopeOnErrors(Operation op, Components components) {
        op.getResponses().forEach((status, response) -> {
            if (isErrorStatus(status)) {
                response.setContent(envelopeContent());
            }
        });
    }

    private void putError(ApiResponses responses, String status, String description, Components components) {
        if (responses.containsKey(status)) {
            return;   // controller 自己写的描述更具体，保留它（content 已在上一步统一指向封套）
        }
        responses.addApiResponse(status, new ApiResponse().description(description).content(envelopeContent()));
    }

    private Content envelopeContent() {
        return new Content().addMediaType("application/json",
                new MediaType().schema(new Schema<>().$ref(Components.COMPONENTS_SCHEMAS_REF + API_ERROR_SCHEMA)));
    }

    private static boolean isErrorStatus(String status) {
        return status.length() == 3 && status.charAt(0) >= '4' && status.charAt(0) <= '5';
    }

    /**
     * 统一错误封套（architecture §3.3）。{@code code} 的取值域<b>不在此复制</b>——以
     * specs/error-codes.md 为准；抄一份进文档就是第二个事实源，必然漂移（正是本 change 要消除的那类事故）。
     */
    private static Schema<?> errorEnvelope() {
        return new ObjectSchema()
                .description("所有非 2xx 响应的统一封套。前端只依赖 code，不依赖 message 文本（架构 A1）。")
                .addProperty("code", new StringSchema().description("契约错误码，取值域见 specs/error-codes.md。"))
                .addProperty("message", new StringSchema().description("人类可读说明，不参与分支判断。"))
                .addProperty("fieldErrors", new ArraySchema()
                        .description("字段级错误，仅校验失败时出现。")
                        .items(new ObjectSchema()
                                .addProperty("field", new StringSchema())
                                .addProperty("message", new StringSchema())
                                .addProperty("code", new StringSchema()
                                        .description("可选的机器分支码（如 CITY_UNKNOWN）。"))))
                .addProperty("traceId", new StringSchema().description("可选，排障用。"))
                .required(List.of("code", "message"));
    }
}

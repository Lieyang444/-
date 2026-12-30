package com.myfirstproject.backend.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** L-7：BodyFields 显式钉 Jackson StreamReadConstraints，深嵌套 ⇒ 400 MALFORMED_REQUEST 而非 500/OOM。 */
class BodyFieldsTest {

    @Test
    @DisplayName("L-7 深嵌套 100 层（<64KB）被约束拒绝为 MALFORMED_REQUEST，正常小对象不受影响")
    void rejectsDeeplyNestedJsonAsMalformed() {
        String deep = "{\"x\":" + "{\"a\":".repeat(100) + "1" + "}".repeat(100) + "}";
        assertThat(deep.length()).isLessThan(65_536);

        assertThatThrownBy(() -> BodyFields.parseObject(deep))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status().value()).isEqualTo(400);
                    assertThat(e.code()).isEqualTo("MALFORMED_REQUEST");
                });

        assertThat(BodyFields.parse("{\"title\":\"ok\"}", java.util.Set.of("title"))
                .path("title").asString()).isEqualTo("ok");
    }
}

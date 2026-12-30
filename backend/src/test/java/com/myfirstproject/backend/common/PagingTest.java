package com.myfirstproject.backend.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 页参数裁决单测（add-post-list-stats-pagination D6）：上限是<b>调用方</b>的属性，
 * 不是模块的属性——帖子列表读面 R12 要 100，评论/回复/我的收藏三读面仍是 50。
 * 直接改 {@code MAX_PAGE_SIZE} 等于偷偷放宽三个已归档契约，所以这里两头都钉。
 * 本类与 {@code Paging} 同随 add-article-engagement design D6 搬到 {@code common}，断言集零变更
 * （搬家只改包名与可见性，不改口径）。
 */
class PagingTest {

    @Test
    @DisplayName("传进来的上限生效：size=500 在 100 处钳住（钳制而非报错）")
    void maxSizeIsCallers() {
        Paging.Window w = Paging.of(null, "500", 100);
        assertThat(w.page()).isEqualTo(1);
        assertThat(w.size()).isEqualTo(100);
        assertThat(w.offset()).isZero();
        assertThat(Paging.of("2", "150", 100).offset()).isEqualTo(100);
    }

    @Test
    @DisplayName("旧签名仍是 50：三读面的既有契约不随本 change 放宽")
    void legacyCeilingUnchanged() {
        assertThat(Paging.of(null, "500").size()).isEqualTo(Paging.MAX_PAGE_SIZE);
        assertThat(Paging.MAX_PAGE_SIZE).isEqualTo(50);
        assertThat(Paging.of(null, "20").size()).isEqualTo(20);
    }

    @Test
    @DisplayName("缺省 20；非法值才报错且 fieldErrors 指向正确的字段")
    void defaultsAndInvalid() {
        assertThat(Paging.of(null, null, 100).size()).isEqualTo(Paging.DEFAULT_PAGE_SIZE);
        assertThatThrownBy(() -> Paging.of(null, "0", 100))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                    assertThat(e.fieldErrors()).extracting(ApiException.FieldError::field).containsExactly("size");
                });
        assertThatThrownBy(() -> Paging.of(null, "abc", 100))
                .isInstanceOfSatisfying(ApiException.class, e ->
                        assertThat(e.fieldErrors()).extracting(ApiException.FieldError::field).containsExactly("size"));
        assertThatThrownBy(() -> Paging.of("0", null, 100))
                .isInstanceOfSatisfying(ApiException.class, e ->
                        assertThat(e.fieldErrors()).extracting(ApiException.FieldError::field).containsExactly("page"));
    }

    @Test
    @DisplayName("R6 S6.1/S6.2 全局页上界：10001、int 最大值与溢出值都 400 VALIDATION_FAILED(field=page)")
    void globalPageCeilingRejectsOverflow() {
        assertThat(Paging.MAX_PAGE).isEqualTo(10_000);
        for (String raw : new String[]{"10001", "2147483647", "2147483648"}) {
            assertThatThrownBy(() -> Paging.of(raw, "100", 100))
                    .as("page=" + raw + " 必须被挡在 SQL 之前")
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                        assertThat(e.fieldErrors()).extracting(ApiException.FieldError::field).contains("page");
                    });
        }
    }

    @Test
    @DisplayName("R6 S6.3 上界内正常：page=10000/size=100 ⇒ long offset=999900，无 int 溢出")
    void maxPageOffsetIsLongAndExact() {
        Paging.Window w = Paging.of("10000", "100", 100);
        assertThat(w.offset()).isEqualTo(999_900L);
    }
}

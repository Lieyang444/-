package com.myfirstproject.backend.common;

import java.util.ArrayList;
import java.util.List;

import com.myfirstproject.backend.common.ApiException.FieldError;
import org.springframework.http.HttpStatus;

/**
 * 分页读面共用的页参数裁决：community 四面（顶层评论 / 回复 / 我的收藏 / 帖子列表）＋
 * articles 面（文章评论列表 / 回复列表）。add-article-engagement design D6 把它从
 * {@code community} 提到本包——第三份复制正在成型（{@code PostService.intParam} 正是本类的原型），
 * 搬家是 import-only + 可见性放宽，<b>口径零变更</b>（判例：游标三份收敛成 {@link CursorService}）。
 *
 * <p>口径与 articles 列表逐条同形：page 从 1 起，size 缺省 20、超上限<b>钳制</b>而非报错
 * （客户端多要一点不该被打回，服务端自己有边界），非法值（非整数、小于 1）才走
 * {@code VALIDATION_FAILED} 的 fieldErrors。共用一份，是为了让这些读面<b>将来也只能一起变</b>；
 * 唯一的差别是上限由调用方给出（见 {@link #of(String, String, int)}），50 是既有契约、
 * 100 只有帖子列表读面（community R12）在传。
 */
public final class Paging {

    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;
    /** 全局页上界（R6 S6.1）：deep-offset 是廉价的 DB DoS，且 int 乘法在 2^31 附近会溢出成负 offset。 */
    public static final int MAX_PAGE = 10_000;

    private Paging() {
    }

    public record Window(int page, int size) {

        /** 原生 SQL 的 OFFSET；以 long 计算，值有界 ≤ 999,900，绝不出现 int 溢出负偏移。 */
        public long offset() {
            return (long) (page - 1) * size;
        }
    }

    public static Window of(String pageRaw, String sizeRaw) {
        return of(pageRaw, sizeRaw, MAX_PAGE_SIZE);
    }

    /**
     * 上限由<b>调用方</b>传入：帖子列表读面（community R12）要 100，评论/回复/我的收藏仍是 50。
     * 放宽哪一面是一条契约决定，不该由共用常量替三个已归档契约做，所以 100 只有 R12 在传。
     */
    public static Window of(String pageRaw, String sizeRaw, int maxSize) {
        List<FieldError> errors = new ArrayList<>();
        int page = intParam(pageRaw, DEFAULT_PAGE, "page", errors);
        int size = intParam(sizeRaw, DEFAULT_PAGE_SIZE, "size", errors);
        if (page > MAX_PAGE) {
            errors.add(new FieldError("page", "Must be " + MAX_PAGE + " or less."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errors);
        }
        return new Window(page, Math.min(size, maxSize));
    }

    private static int intParam(String raw, int defaultValue, String field, List<FieldError> errors) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 1) {
                errors.add(new FieldError(field, "Must be 1 or greater."));
                return defaultValue;
            }
            return value;
        } catch (NumberFormatException e) {
            errors.add(new FieldError(field, "Must be an integer."));
            return defaultValue;
        }
    }
}

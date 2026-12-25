package com.myfirstproject.backend.post;

/** spec R1 status(draft|published)：与 V12 ENUM 一一对应，未知值 fail-closed（仿 auth/UserStatus 模式）。 */
public enum PostStatus {
    DRAFT("draft"),
    PUBLISHED("published");

    private final String dbValue;

    PostStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    /** DB 值非法时抛异常（fail-closed），绝不静默回落 draft。 */
    public static PostStatus fromDb(String value) {
        if (value != null) {
            for (PostStatus status : values()) {
                if (status.dbValue.equals(value)) return status;
            }
        }
        throw new IllegalStateException("Unrecognized articles.status value");
    }
}

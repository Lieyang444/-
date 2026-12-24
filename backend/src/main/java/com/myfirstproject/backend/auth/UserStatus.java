package com.myfirstproject.backend.auth;

/** users.status 四态（add-auth-security-and-status R9）；与 V8 ENUM 一一对应，未知值 fail-closed。 */
public enum UserStatus {
    ACTIVE("active"),
    LOCKED("locked"),
    DELETED("deleted"),
    EMAIL_UNVERIFIED("email_unverified");

    private final String dbValue;

    UserStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    /** DB 值非法时抛异常（由上层 fail-closed），绝不静默回落 active。 */
    public static UserStatus fromDb(String value) {
        if (value != null) {
            for (UserStatus status : values()) {
                if (status.dbValue.equals(value)) return status;
            }
        }
        throw new IllegalStateException("Unrecognized users.status value");
    }
}

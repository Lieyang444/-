-- account spec §3.1：trip_profiles 1:1 users。
-- 裁决：cityCode 暂不加 FK→cities —— cities 表由 add-attraction-guides 建；
-- 过渡期应用层白名单校验（spec §3.2 八城），guides 迁移落地后由后续 change 补 FK（V3 起）。
CREATE TABLE trip_profiles (
    userId             CHAR(36) NOT NULL,
    cityCode           CHAR(6)  NULL,
    entryDate          DATE     NULL,
    docType            ENUM('passport', 'travelDocument', 'other') NULL,
    paymentSetupStatus ENUM('none', 'alipay', 'wechat', 'both') NOT NULL DEFAULT 'none',
    createdAt          DATETIME(3) NOT NULL COMMENT 'UTC',
    updatedAt          DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId),
    CONSTRAINT fk_tp_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

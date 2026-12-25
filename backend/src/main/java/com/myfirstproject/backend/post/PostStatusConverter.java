package com.myfirstproject.backend.post;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * @Enumerated(STRING) 存的是常量名（DRAFT），与 ENUM('draft','published') 列不是一个东西——
 * 必须走显式转换器；autoApply 让所有 PostStatus 属性（含派生查询参数）统一经它翻译。
 */
@Converter(autoApply = true)
public class PostStatusConverter implements AttributeConverter<PostStatus, String> {

    @Override
    public String convertToDatabaseColumn(PostStatus status) {
        return status.dbValue();
    }

    @Override
    public PostStatus convertToEntityAttribute(String dbValue) {
        return PostStatus.fromDb(dbValue);
    }
}

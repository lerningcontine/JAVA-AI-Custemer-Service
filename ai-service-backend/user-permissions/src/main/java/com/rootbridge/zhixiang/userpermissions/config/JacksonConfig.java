package com.rootbridge.zhixiang.userpermissions.config;

import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 雪花 ID 为 19 位 Long，超过 JavaScript Number.MAX_SAFE_INTEGER（16 位）。
 * 若以 JSON number 返回，前端 JSON.parse 会丢失末位精度，导致编辑/删除时
 * 把错误 ID 传回后端并返回「用户不存在」。
 * 统一将 Long 序列化为字符串；Integer / Byte（如 code、status）仍保持数字。
 */
@Configuration
public class JacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer longIdToStringCustomizer() {
        return builder -> builder.serializerByType(Long.class, ToStringSerializer.instance);
    }
}

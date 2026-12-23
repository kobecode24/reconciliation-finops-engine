package com.finops.worker.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

import java.math.BigDecimal;

@Configuration
public class JsonConfig {

    /** Amounts are written as text: JavaScript would read a JSON number as floating point. */
    @Bean
    public JsonMapperBuilderCustomizer amountsAsText() {
        return builder -> builder.addModule(new SimpleModule().addSerializer(new StdSerializer<BigDecimal>(BigDecimal.class) {
            @Override
            public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
                generator.writeString(value.toPlainString());
            }
        }));
    }
}

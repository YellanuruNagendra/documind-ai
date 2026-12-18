package com.documind.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.*;

@Configuration
public class JsonSafetyConfig {
    @Bean Jackson2ObjectMapperBuilderCustomizer strictJson() {
        return builder->builder.featuresToEnable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION,DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .featuresToDisable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .postConfigurer(mapper->{
                    mapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(32).maxStringLength(20000).maxNumberLength(100).build());
                    mapper.coercionConfigFor(LogicalType.Textual)
                            .setCoercion(CoercionInputShape.Integer,CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Float,CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Boolean,CoercionAction.Fail);
                });
    }
}

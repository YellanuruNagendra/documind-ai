package com.documind.config;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;

/** Fail closed for the named deployment profile; no provider key is mandatory for local startup. */
@Configuration @Profile("production")
public class ProductionConfig {
    @Bean SmartInitializingSingleton productionBoundary(@Value("${documind.auth.cookie-secure}") boolean secure,
                                                        @Value("${documind.evaluation.enabled}") boolean evaluation,
                                                        @Value("${documind.public-origin:}") String origin) {
        return ()->{
            if(!secure || evaluation || origin.isBlank() || !"https".equalsIgnoreCase(ProviderEndpoint.require(origin).getScheme()))
                throw new IllegalStateException("Production requires secure cookies, disabled evaluation export and an HTTPS PUBLIC_ORIGIN");
        };
    }
}

package com.documind.auth;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class DemoWebConfig implements WebMvcConfigurer {
    private final DemoReadOnlyInterceptor demoInterceptor;
    public DemoWebConfig(DemoReadOnlyInterceptor demoInterceptor){this.demoInterceptor=demoInterceptor;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(demoInterceptor).addPathPatterns("/api/**");}
}

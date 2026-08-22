package com.minispread.recommend.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置: 小程序端鉴权 + 限流拦截器，拦截全部 /api/video/**
 * 注册顺序即执行顺序: 先鉴权（解析身份注入 attribute），后限流（读 attribute 计数）
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    private final RateLimitInterceptor rateLimitInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/video/**");
        registry.addInterceptor(rateLimitInterceptor)
                .addPathPatterns("/api/video/**");
    }
}

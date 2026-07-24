package com.minispread.admin.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置
 * 1. 静态资源映射: /uploads/** → 本地 ./uploads/ 目录
 * 2. CORS 配置: 允许小程序跨域请求
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${mini-spread.upload.path}")
    private String uploadPath;

    /**
     * 静态资源映射
     * 前端通过 http://localhost:8082/uploads/videos/xxx.mp4 访问视频
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:" + uploadPath + "/");
    }

    /**
     * CORS 跨域配置
     * 允许小程序开发工具和浏览器跨域访问
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true);

        // 静态资源也允许跨域
        registry.addMapping("/uploads/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "OPTIONS")
                .allowedHeaders("*");
    }
}

package com.impulsecourt.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*", "https://*.run.app")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .maxAge(3600);
    }

    /**
     * Single-container SPA routing for Cloud Run: serves bundled React {@code client/dist}
     * assets from {@code classpath:/static/} and falls back to {@code index.html} for
     * client-side routes while keeping {@code /api/**}, {@code /h2-console/**}, and missing
     * file-extension assets cleanly returning HTTP 404.
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath, Resource location) throws IOException {
                        if (resourcePath != null && !resourcePath.isBlank() && !resourcePath.endsWith("/")) {
                            Resource requested = location.createRelative(resourcePath);
                            if (requested.exists() && requested.isReadable()) {
                                return requested;
                            }
                        }
                        if (shouldBypassSpaFallback(resourcePath)) {
                            return null;
                        }
                        Resource spaEntry = new ClassPathResource("/static/index.html");
                        return (spaEntry.exists() && spaEntry.isReadable()) ? spaEntry : null;
                    }
                });
    }

    static boolean shouldBypassSpaFallback(String resourcePath) {
        if (resourcePath == null) {
            return false;
        }
        String normalized = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        if (normalized.equals("api") || normalized.startsWith("api/")) {
            return true;
        }
        if (normalized.equals("h2-console") || normalized.startsWith("h2-console/")) {
            return true;
        }
        if (normalized.equals("error") || normalized.startsWith("error/")) {
            return true;
        }
        int lastSlash = normalized.lastIndexOf('/');
        String lastSegment = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
        return lastSegment.contains(".");
    }
}

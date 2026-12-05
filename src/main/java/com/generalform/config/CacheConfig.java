package com.generalform.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Caffeine in-memory cache for hot read paths (form templates, export configs).
 * Evicting is handled via @CacheEvict on write operations so reads stay fresh.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String FORMS = "forms";
    public static final String EXPORT_CONFIGS = "exportConfigs";

    @Bean
    public CacheManager cacheManager() {
        CaffeineCacheManager cacheManager = new CaffeineCacheManager(FORMS, EXPORT_CONFIGS);
        cacheManager.setCaffeine(Caffeine.newBuilder()
                .maximumSize(500)
                .expireAfterWrite(Duration.ofMinutes(5)));
        return cacheManager;
    }
}

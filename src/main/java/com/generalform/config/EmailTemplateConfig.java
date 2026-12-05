package com.generalform.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver;
import org.thymeleaf.templateresolver.ITemplateResolver;
import org.thymeleaf.templateresolver.UrlTemplateResolver;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Slf4j
@Configuration
public class EmailTemplateConfig {

    @Value("${app.templates.path:}")
    private String templatesPath;

    @Bean
    @Primary
    public ITemplateResolver templateResolver() {
        UrlTemplateResolver resolver = new UrlTemplateResolver();
        String prefix = resolvePrefix();
        resolver.setPrefix("file:" + prefix);
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        resolver.setCharacterEncoding("UTF-8");
        resolver.setOrder(1);
        resolver.setCheckExistence(true);
        resolver.setCacheable(false);
        log.info("[TEMPLATE-MOUNT] UrlTemplateResolver prefix='file:{}' order=1 cacheable=false", prefix);
        return resolver;
    }

    @Bean
    public ITemplateResolver classpathTemplateResolver() {
        SpringResourceTemplateResolver resolver = new SpringResourceTemplateResolver();
        resolver.setPrefix("classpath:templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        resolver.setCharacterEncoding("UTF-8");
        resolver.setOrder(2);
        resolver.setCacheable(false);
        log.info("[TEMPLATE-MOUNT] SpringResourceTemplateResolver prefix='classpath:templates/' order=2");
        return resolver;
    }

    @Bean
    @Primary
    public SpringTemplateEngine templateEngine(@Qualifier("templateResolver") ITemplateResolver fileResolver, @Qualifier("classpathTemplateResolver") ITemplateResolver classpathResolver) {
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.addTemplateResolver(fileResolver);
        engine.addTemplateResolver(classpathResolver);
        log.info("[TEMPLATE-MOUNT] TemplateEngine configured with UrlTemplateResolver + SpringResource fallback");
        return engine;
    }

    @PostConstruct
    public void seedMountIfNeeded() {
        seedSingleTemplate("email-insurance.html");
        seedSingleTemplate("email-esi.html");
    }

    private void seedSingleTemplate(String fileName) {
        try {
            String prefix = resolvePrefix();
            Path mountFile = Paths.get(prefix, fileName);
            if (Files.exists(mountFile)) {
                log.info("[TEMPLATE-MOUNT] mount file exists: {}", mountFile);
                return;
            }
            Path mountDir = Paths.get(prefix);
            if (!Files.exists(mountDir)) {
                log.info("[TEMPLATE-MOUNT] mount dir not exists, skip seed: {}", mountDir);
                return;
            }
            ClassPathResource cp = new ClassPathResource("templates/" + fileName);
            if (!cp.exists()) {
                log.warn("[TEMPLATE-MOUNT] classpath template not found, skip seed: {}", fileName);
                return;
            }
            Files.createDirectories(mountDir);
            Files.copy(cp.getInputStream(), mountFile);
            log.info("[TEMPLATE-MOUNT] seeded mount file from classpath: {} -> {}", cp.getPath(), mountFile);
        } catch (Exception e) {
            log.warn("[TEMPLATE-MOUNT] seed failed: {}", e.getMessage());
        }
    }

    private String resolvePrefix() {
        if (templatesPath == null || templatesPath.isBlank()) {
            String defaultMount = System.getenv("TEMPLATE_MOUNT_PATH");
            if (defaultMount != null && !defaultMount.isBlank()) {
                return ensureTrailingSlash(stripFileScheme(defaultMount));
            }
            return ensureTrailingSlash(System.getProperty("user.dir") + "/backend/src/main/resources/templates");
        }
        String p = stripFileScheme(templatesPath.trim());
        return ensureTrailingSlash(p);
    }

    private String stripFileScheme(String p) {
        if (p.startsWith("file:")) {
            return p.substring(5);
        }
        return p;
    }

    private String ensureTrailingSlash(String p) {
        if (!p.endsWith("/") && !p.endsWith("\\")) {
            return p + "/";
        }
        return p;
    }
}

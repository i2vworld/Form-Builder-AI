package com.generalform.service;

import com.generalform.dto.EmailResponseTemplateDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class EmailResponseTemplateCatalog {

    private static final Pattern TITLE = Pattern.compile("<title>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern DESCRIPTION = Pattern.compile("<meta\\s+name=[\"']description[\"']\\s+content=[\"'](.*?)[\"']", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final Map<String, EmailResponseTemplateDto> templates = new LinkedHashMap<>();

    public EmailResponseTemplateCatalog() {
        load();
    }

    private void load() {
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath*:templates/email-responses/*.html");
            List<Resource> sorted = new ArrayList<>(Arrays.asList(resources));
            sorted.sort(Comparator.comparing((Resource r) -> Objects.toString(r.getFilename(), "")));
            for (Resource resource : sorted) {
                String filename = resource.getFilename();
                if (filename == null || !filename.endsWith(".html")) continue;
                String id = filename.substring(0, filename.length() - 5);
                String html;
                try (InputStream in = resource.getInputStream()) {
                    html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                String title = firstGroup(TITLE, html);
                String description = firstGroup(DESCRIPTION, html);
                String name = title != null ? title.replace("{formName}", "").replaceAll("[\\s\\-–]+$", "").trim() : humanize(id);
                templates.put(id, new EmailResponseTemplateDto(
                        id,
                        name.isBlank() ? humanize(id) : name,
                        description != null ? description.trim() : "",
                        title != null && !title.isBlank() ? title.trim() : "Form submission - {formName}"));
            }
            log.info("Loaded {} email response template(s): {}", templates.size(), templates.keySet());
        } catch (Exception e) {
            log.warn("Failed to scan email response templates: {}", e.getMessage());
        }
    }

    public List<EmailResponseTemplateDto> list() {
        return List.copyOf(templates.values());
    }

    public EmailResponseTemplateDto get(String id) {
        return id != null ? templates.get(id) : null;
    }

    public String defaultId() {
        if (templates.containsKey("submission-receipt")) return "submission-receipt";
        return templates.keySet().stream().findFirst().orElse(null);
    }

    private static String firstGroup(Pattern pattern, String value) {
        Matcher matcher = pattern.matcher(value);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private static String humanize(String id) {
        String[] parts = id.split("[-_]");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) continue;
            if (!builder.isEmpty()) builder.append(' ');
            builder.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return builder.toString();
    }
}

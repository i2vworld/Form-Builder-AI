package com.generalform.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

/**
 * Delegates form analytics authorization to the I2V identity API so the
 * frontend session token is validated by its issuer and the assigned module
 * permissions are checked server-side.
 */
@Slf4j
@Component
public class FormAnalyticsAuthorizationService {

    private final RestClient restClient;
    private final URI permissionsUri;

    public FormAnalyticsAuthorizationService(@Value("${I2V_AUTH_API_BASE_URL:}") String apiBaseUrl) {
        this.permissionsUri = buildPermissionsUri(apiBaseUrl);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(6));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    public void requireFormAnalyticsAdminAccess(String authorizationHeader) {
        if (!StringUtils.hasText(authorizationHeader)
                || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)
                || authorizationHeader.substring(7).isBlank()) {
            throw new ResponseStatusException(UNAUTHORIZED, "Sign in to use form analytics.");
        }
        if (permissionsUri == null) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,
                    "Form analytics authorization is not configured on the backend.");
        }

        JsonNode response;
        try {
            response = restClient.get()
                    .uri(permissionsUri)
                    .header("Authorization", authorizationHeader)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            log.warn("I2V permissions check failed with HTTP status {}", status);
            if (status == 401) {
                throw new ResponseStatusException(UNAUTHORIZED, "Your session is invalid or expired. Sign in again.");
            }
            if (status == 403) {
                throw new ResponseStatusException(FORBIDDEN,
                        "Your account does not have admin access to form analytics.");
            }
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,
                    "The account permissions service is temporarily unavailable.");
        } catch (ResourceAccessException exception) {
            log.warn("I2V permissions service could not be reached.");
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,
                    "The account permissions service is temporarily unavailable.");
        }

        JsonNode permissions = response == null ? null : response.path("data");
        if (permissions == null || !permissions.isObject()) {
            throw new ResponseStatusException(BAD_GATEWAY,
                    "The account permissions service returned an invalid response.");
        }
        if (!permissions.path("isEmployee").asBoolean(false) || !hasAdminFormRoute(permissions)) {
            throw new ResponseStatusException(FORBIDDEN,
                    "Your account does not have admin access to form analytics.");
        }
    }

    private URI buildPermissionsUri(String apiBaseUrl) {
        if (!StringUtils.hasText(apiBaseUrl)) return null;
        String base = apiBaseUrl.trim().replaceAll("/+$", "");
        URI parsed = URI.create(base);
        boolean localHttp = "http".equalsIgnoreCase(parsed.getScheme())
                && ("localhost".equalsIgnoreCase(parsed.getHost()) || "127.0.0.1".equals(parsed.getHost()));
        if ((!"https".equalsIgnoreCase(parsed.getScheme()) && !localHttp)
                || !StringUtils.hasText(parsed.getHost())
                || parsed.getUserInfo() != null
                || parsed.getRawQuery() != null
                || parsed.getRawFragment() != null) {
            throw new IllegalStateException("I2V_AUTH_API_BASE_URL must be an HTTPS API base URL.");
        }
        String path = parsed.getPath() == null ? "" : parsed.getPath().replaceAll("/+$", "");
        String apiBase = path.endsWith("/api") ? base : base + "/api";
        return URI.create(apiBase + "/module-access/my-permissions");
    }

    private boolean hasAdminFormRoute(JsonNode permissions) {
        return containsAdminFormRoute(permissions.path("modulesByRoute"), true)
                || containsAdminFormRoute(permissions.path("modules"), false);
    }

    private boolean containsAdminFormRoute(JsonNode modules, boolean routeIsKey) {
        if (modules == null || !modules.isObject()) return false;
        Iterator<Map.Entry<String, JsonNode>> entries = modules.fields();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            JsonNode permission = entry.getValue();
            String route = routeIsKey ? entry.getKey() : permission.path("routePath").asText("");
            String normalizedRoute = route.trim().toLowerCase().replaceAll("/+$", "");
            boolean formRoute = "/form_gen".equals(normalizedRoute)
                    || "/form".equals(normalizedRoute)
                    || normalizedRoute.startsWith("/response/")
                    || normalizedRoute.startsWith("/analist/");
            boolean admin = "ADMIN".equalsIgnoreCase(permission.path("accessLevelName").asText())
                    || permission.path("delete").asBoolean(false)
                    || permission.path("approve").asBoolean(false);
            if (formRoute && admin) return true;
        }
        return false;
    }
}

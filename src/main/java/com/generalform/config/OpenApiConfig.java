package com.generalform.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.info.License;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.servers.Server;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(
        info = @Info(
                title = "General Form Enterprise API",
                version = "1.0.0",
                description = """
                        Enterprise dynamic form builder REST API.
                        Compliance: GDPR (data subject export/erase), HIPAA (PHI masking, AES-256-GCM encryption),
                        SOX (tamper-evident audit trail with SHA-256 hash chaining, retention).
                        """,
                contact = @Contact(name = "Platform Team", email = "platform@i2vworld.com"),
                license = @License(name = "Proprietary")
        ),
        servers = @Server(url = "${app.base-url:http://localhost:8080}"),
        security = @SecurityRequirement(name = "bearer-jwt")
)
@SecurityScheme(
        name = "bearer-jwt",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "Obtain a token via POST /api/auth/login, then pass it as: Authorization: Bearer <token>"
)
public class OpenApiConfig {
}

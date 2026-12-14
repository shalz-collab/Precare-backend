package com.precare.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * The OpenAPI document at /openapi.json is the client contract: generate Swift (iOS),
 * Kotlin (Android) or TypeScript (web) clients from it with openapi-generator.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI preCareOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("PreCare API")
                        .version("1.0.0")
                        .description("Platform-neutral REST API for the PreCare maternal-health app. "
                                + "JSON uses snake_case; timestamps are ISO-8601 UTC; authenticate with "
                                + "'Authorization: Bearer <access_token>' from /auth/login."))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}

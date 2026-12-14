package com.precare.auth;

import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.precare.common.ApiException;
import com.precare.config.PreCareProperties;

/**
 * Verifies a Supabase OAuth access token (e.g. from "Sign in with Google") by asking Supabase who
 * it belongs to. Works the same for iOS, Android and web clients. Disabled unless
 * SUPABASE_URL and SUPABASE_ANON_KEY are configured; no keys are hard-coded.
 */
@Component
public class SupabaseIdentityClient {

    private static final Logger log = LoggerFactory.getLogger(SupabaseIdentityClient.class);

    public record Identity(String email, String fullName) {
    }

    private final PreCareProperties.Supabase cfg;
    private final RestClient http;

    public SupabaseIdentityClient(PreCareProperties props) {
        this.cfg = props.auth().supabase();
        this.http = RestClient.create();
    }

    public Identity verify(String accessToken) {
        if (cfg == null || !cfg.configured()) {
            throw new ApiException(HttpStatus.NOT_IMPLEMENTED,
                    "Social sign-in is not configured on this server (set SUPABASE_URL and SUPABASE_ANON_KEY).");
        }
        Map<?, ?> body;
        try {
            body = http.get()
                    .uri(cfg.url().replaceAll("/+$", "") + "/auth/v1/user")
                    .header("apikey", cfg.anonKey())
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientException e) {
            log.info("Supabase token verification failed: {}", e.getMessage());
            throw ApiException.unauthorized("Invalid or expired sign-in session");
        }
        if (body == null || !(body.get("email") instanceof String email) || email.isBlank()) {
            throw ApiException.unauthorized("Sign-in session has no e-mail address");
        }
        String name = Optional.ofNullable(body.get("user_metadata"))
                .filter(Map.class::isInstance).map(Map.class::cast)
                .map(meta -> meta.getOrDefault("full_name", meta.get("name")))
                .map(Object::toString)
                .orElse(email.substring(0, email.indexOf('@') > 0 ? email.indexOf('@') : email.length()));
        return new Identity(email, name);
    }
}

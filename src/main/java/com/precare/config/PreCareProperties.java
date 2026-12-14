package com.precare.config;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * All application-specific settings, bound from the {@code precare.*} namespace.
 * Every value can be overridden with an environment variable, e.g.
 * {@code PRECARE_JWT_SECRET}, {@code PRECARE_STORAGE_LOCAL_DIR}.
 */
@ConfigurationProperties(prefix = "precare")
public record PreCareProperties(
        Jwt jwt,
        Auth auth,
        Storage storage,
        Ocr ocr,
        Ai ai,
        Cors cors,
        String timezone) {

    public record Jwt(String secret, String issuer, Duration accessTokenTtl, Duration refreshTokenTtl) {
    }

    public record Auth(
            /* Roles a user may pick for themselves at sign-up. ADMIN is never self-assignable. */
            List<String> selfRegistrationRoles,
            Duration passwordResetTtl,
            Supabase supabase,
            Google google) {
    }

    /**
     * Sign in with Google. {@code clientIds} are the OAuth client IDs whose ID tokens are accepted
     * (the token's audience): the Web client ID that Android passes as serverClientId, plus the iOS
     * client ID if an iOS app is added.
     */
    public record Google(List<String> clientIds, String jwksUri) {
        public List<String> acceptedClientIds() {
            return clientIds == null ? List.of()
                    : clientIds.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }

        public boolean configured() {
            return !acceptedClientIds().isEmpty();
        }
    }

    public record Supabase(String url, String anonKey) {
        public boolean configured() {
            return url != null && !url.isBlank() && anonKey != null && !anonKey.isBlank();
        }
    }

    public record Storage(String localDir, long maxUploadBytes) {
    }

    public record Ocr(String tesseractCommand, Duration timeout) {
    }

    /**
     * Ask Maya's AI fallback: a chain of chat providers tried in {@code order}. A provider that
     * fails or hits its rate limit is skipped for a cool-down period and the next one is used.
     */
    public record Ai(
            boolean enabled,
            /* Provider names, first is tried first. Empty = the order of {@code providers}. */
            List<String> order,
            Duration timeout,
            /* Upper bound for one chat answer across all providers tried. */
            Duration totalTimeout,
            int maxTokens,
            double temperature,
            /* Whether the latest risk level and vitals are put in the prompt sent to providers. */
            boolean shareHealthContext,
            Map<String, AiProvider> providers) {
    }

    /**
     * One provider. {@code type} is {@code openai} (any OpenAI-compatible chat/completions API:
     * Gemini, Groq, OpenRouter, Ollama, Mistral, Cerebras, ...) or {@code anthropic}.
     */
    public record AiProvider(
            String type,
            boolean enabled,
            String baseUrl,
            String apiKey,
            String model,
            boolean keyRequired,
            /* Optional OpenAI-style reasoning_effort sent with each request (e.g. "low"). */
            String reasoningEffort) {

        public boolean hasKey() {
            return apiKey != null && !apiKey.isBlank();
        }

        public boolean configured() {
            return enabled && model != null && !model.isBlank() && (!keyRequired || hasKey());
        }
    }

    public record Cors(List<String> allowedOrigins) {
    }
}

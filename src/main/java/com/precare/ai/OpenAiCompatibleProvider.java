package com.precare.ai;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.precare.common.Json;
import com.precare.config.PreCareProperties.AiProvider;

/**
 * Any API that speaks OpenAI's {@code POST /chat/completions}: Google Gemini, Groq, OpenRouter,
 * Ollama, Mistral, Cerebras, GitHub Models, LM Studio, vLLM, ... Only the base URL, key and
 * model differ between them.
 */
final class OpenAiCompatibleProvider implements ChatProvider {

    /** Reasoning models served by some free providers inline their chain of thought. */
    private static final Pattern THINK_BLOCK = Pattern.compile("(?s)<think>.*?</think>");

    private final String name;
    private final AiProvider cfg;
    private final RestClient http;

    OpenAiCompatibleProvider(String name, AiProvider cfg, Duration timeout) {
        this.name = name;
        this.cfg = cfg;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(timeout);
        String base = cfg.baseUrl().endsWith("/") ? cfg.baseUrl().substring(0, cfg.baseUrl().length() - 1)
                : cfg.baseUrl();
        RestClient.Builder builder = RestClient.builder().requestFactory(factory).baseUrl(base);
        if (cfg.hasKey()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + cfg.apiKey());
        }
        this.http = builder.build();
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String model() {
        return cfg.model();
    }

    @Override
    public String complete(Request request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", request.system()));
        for (Turn t : request.history()) {
            messages.add(Map.of("role", t.fromUser() ? "user" : "assistant", "content", t.text()));
        }
        messages.add(Map.of("role", "user", "content", request.message()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.model());
        body.put("messages", messages);
        body.put("max_tokens", request.maxTokens());
        body.put("temperature", request.temperature());
        body.put("stream", false);
        if (cfg.reasoningEffort() != null && !cfg.reasoningEffort().isBlank()) {
            body.put("reasoning_effort", cfg.reasoningEffort());
        }

        String raw;
        try {
            raw = http.post().uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Json.write(body))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            throw failure(e);
        } catch (ResourceAccessException e) {
            throw new Failure("unreachable or timed out", Duration.ofSeconds(30));
        } catch (RestClientException e) {
            throw new Failure("request failed: " + e.getClass().getSimpleName(), Duration.ofSeconds(30));
        }

        String text = extractText(raw);
        if (text.isBlank()) {
            throw new Failure("empty reply", Duration.ZERO);
        }
        return text;
    }

    static String extractText(String raw) {
        Object choices = raw == null ? null : Json.readMap(raw).get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty() || !(list.get(0) instanceof Map<?, ?> choice)) {
            return "";
        }
        Object message = choice.get("message");
        Object content = message instanceof Map<?, ?> m ? m.get("content") : null;
        String text;
        if (content instanceof String s) {
            text = s;
        } else if (content instanceof List<?> parts) {
            // Some providers return content as a list of {type: "text", text: ...} parts.
            StringBuilder sb = new StringBuilder();
            for (Object p : parts) {
                if (p instanceof Map<?, ?> part && part.get("text") instanceof String t) {
                    sb.append(t);
                }
            }
            text = sb.toString();
        } else {
            text = "";
        }
        return THINK_BLOCK.matcher(text).replaceAll("").strip();
    }

    private Failure failure(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        Duration cooldown;
        if (status == 429) {
            cooldown = retryAfter(e.getResponseHeaders()).orElse(Duration.ofSeconds(60));
        } else if (status == 401 || status == 403 || status == 404) {
            // Bad key, no access to the model, or a retired model name: no point retrying soon.
            cooldown = Duration.ofMinutes(15);
        } else if (status >= 500) {
            cooldown = Duration.ofSeconds(30);
        } else {
            cooldown = Duration.ofSeconds(60);
        }
        return new Failure("HTTP " + status, cooldown);
    }

    private static java.util.Optional<Duration> retryAfter(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return java.util.Optional.empty();
        }
        try {
            long seconds = (long) Math.ceil(Double.parseDouble(value.strip()));
            return java.util.Optional.of(Duration.ofSeconds(Math.min(Math.max(seconds, 1), 3600)));
        } catch (NumberFormatException ignored) {
            return java.util.Optional.empty(); // HTTP-date form: fall back to the default
        }
    }
}

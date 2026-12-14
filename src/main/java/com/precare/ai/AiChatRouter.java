package com.precare.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.precare.config.PreCareProperties;
import com.precare.config.PreCareProperties.AiProvider;

import jakarta.annotation.PreDestroy;

/**
 * Tries the configured chat providers in order and returns the first answer. A provider that is
 * rate-limited, misconfigured or down is skipped for a cool-down period, so free-tier quotas from
 * several vendors add up and one outage never takes Maya offline.
 */
@Component
public class AiChatRouter {

    private static final Logger log = LoggerFactory.getLogger(AiChatRouter.class);

    public record Reply(String text, String provider, String model) {
    }

    private final List<ChatProvider> providers;
    private final List<Map<String, Object>> skipped = new ArrayList<>();
    private final Map<String, Instant> coolingUntil = new ConcurrentHashMap<>();
    private final Map<String, String> lastError = new ConcurrentHashMap<>();
    private final PreCareProperties.Ai cfg;
    private final Clock clock;

    @Autowired
    public AiChatRouter(PreCareProperties props) {
        this(props.ai(), null, Clock.systemUTC());
    }

    /** For tests: explicit providers instead of the ones built from configuration. */
    AiChatRouter(PreCareProperties.Ai cfg, List<ChatProvider> providers, Clock clock) {
        this.cfg = cfg;
        this.clock = clock;
        this.providers = providers != null ? List.copyOf(providers) : build(cfg);
        if (this.providers.isEmpty()) {
            log.info("Ask Maya AI: no provider configured; answers come from built-in rules only");
        } else {
            log.info("Ask Maya AI providers, in order: {}",
                    this.providers.stream().map(p -> p.name() + "(" + p.model() + ")").toList());
        }
    }

    private List<ChatProvider> build(PreCareProperties.Ai cfg) {
        List<ChatProvider> out = new ArrayList<>();
        if (cfg == null || !cfg.enabled() || cfg.providers() == null) {
            return out;
        }
        List<String> order = cfg.order() == null || cfg.order().isEmpty()
                ? List.copyOf(cfg.providers().keySet())
                : cfg.order().stream().map(s -> s.strip().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).toList();
        for (String name : order) {
            AiProvider p = cfg.providers().get(name);
            if (p == null) {
                log.warn("Ask Maya AI: provider '{}' is listed in precare.ai.order but not defined", name);
                continue;
            }
            if (!p.configured()) {
                skipped.add(Map.of("name", name, "reason", p.enabled() ? "no API key or model" : "disabled"));
                continue;
            }
            String type = p.type() == null ? "openai" : p.type().toLowerCase(Locale.ROOT);
            switch (type) {
                case "openai" -> out.add(new OpenAiCompatibleProvider(name, p, cfg.timeout()));
                case "anthropic" -> out.add(new ClaudeProvider(name, p, cfg.timeout()));
                default -> log.warn("Ask Maya AI: provider '{}' has unknown type '{}'", name, p.type());
            }
        }
        return out;
    }

    public boolean enabled() {
        return !providers.isEmpty();
    }

    public Optional<Reply> reply(String system, List<ChatProvider.Turn> history, String message) {
        if (providers.isEmpty()) {
            return Optional.empty();
        }
        ChatProvider.Request request = new ChatProvider.Request(system, history, message, cfg.maxTokens(),
                cfg.temperature());
        Instant deadline = clock.instant().plus(cfg.totalTimeout());
        for (ChatProvider p : providers) {
            Instant now = clock.instant();
            if (now.isAfter(deadline)) {
                log.warn("Ask Maya AI: time budget used up; falling back to built-in reply");
                break;
            }
            Instant until = coolingUntil.get(p.name());
            if (until != null && now.isBefore(until)) {
                continue;
            }
            try {
                String text = p.complete(request);
                coolingUntil.remove(p.name());
                lastError.remove(p.name());
                return Optional.of(new Reply(text, p.name(), p.model()));
            } catch (ChatProvider.Failure f) {
                lastError.put(p.name(), f.getMessage());
                if (!f.cooldown().isZero()) {
                    coolingUntil.put(p.name(), clock.instant().plus(f.cooldown()));
                }
                // Never log the conversation: it is health data.
                log.warn("Ask Maya AI: {} failed ({}); trying next provider", p.name(), f.getMessage());
            } catch (RuntimeException e) {
                lastError.put(p.name(), e.getClass().getSimpleName());
                coolingUntil.put(p.name(), clock.instant().plus(Duration.ofSeconds(30)));
                log.warn("Ask Maya AI: {} failed unexpectedly", p.name(), e);
            }
        }
        return Optional.empty();
    }

    /** Operator view of the chain, without secrets. */
    public List<Map<String, Object>> status() {
        Instant now = clock.instant();
        List<Map<String, Object>> out = new ArrayList<>();
        int position = 1;
        for (ChatProvider p : providers) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("position", position++);
            row.put("name", p.name());
            row.put("model", p.model());
            Instant until = coolingUntil.get(p.name());
            boolean cooling = until != null && now.isBefore(until);
            row.put("available", !cooling);
            row.put("cooling_down_until", cooling ? until : null);
            row.put("last_error", lastError.get(p.name()));
            out.add(row);
        }
        for (Map<String, Object> s : skipped) {
            Map<String, Object> row = new LinkedHashMap<>(s);
            row.put("available", false);
            out.add(row);
        }
        return out;
    }

    @PreDestroy
    void close() {
        providers.forEach(ChatProvider::close);
    }
}

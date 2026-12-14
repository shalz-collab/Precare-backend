package com.precare.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.precare.common.Json;
import com.precare.config.PreCareProperties;
import com.precare.config.PreCareProperties.AiProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** The provider chain against a fake OpenAI-compatible server: failover, cool-down, parsing. */
class AiChatRouterTest {

    private HttpServer server;
    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> lastBody = new ConcurrentHashMap<>();
    private final Map<String, String> lastAuth = new ConcurrentHashMap<>();
    private final MutableClock clock = new MutableClock();

    private static final PreCareProperties.Ai CFG = new PreCareProperties.Ai(true, List.of(),
            Duration.ofSeconds(5), Duration.ofSeconds(30), 256, 0.3, true, Map.of());

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        route("limited", ex -> respond(ex, 429, "{\"error\":\"rate limited\"}", "120"));
        route("broken", ex -> respond(ex, 500, "oops", null));
        route("badkey", ex -> respond(ex, 401, "{\"error\":\"invalid key\"}", null));
        route("good", ex -> respond(ex, 200,
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"<think>internal</think>Hello from good\"}}]}",
                null));
        route("parts", ex -> respond(ex, 200,
                "{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Part one. \"},{\"type\":\"text\",\"text\":\"Part two.\"}]}}]}",
                null));
        route("empty", ex -> respond(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"\"}}]}", null));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void failsOverAndSkipsRateLimitedProviderUntilRetryAfterPasses() {
        AiChatRouter router = router(provider("limited", "key-l"), provider("broken", "key-b"),
                provider("good", "key-g"));

        var first = router.reply("system prompt", List.of(new ChatProvider.Turn(true, "earlier question"),
                new ChatProvider.Turn(false, "earlier answer")), "new question");
        assertThat(first).isPresent();
        assertThat(first.get().provider()).isEqualTo("good");
        assertThat(first.get().text()).isEqualTo("Hello from good");
        assertThat(hits("limited")).isEqualTo(1);
        assertThat(hits("broken")).isEqualTo(1);

        // Request shape: OpenAI chat/completions with system + history + user and a bearer key.
        Map<String, Object> body = lastBody.get("good");
        assertThat(body).containsEntry("model", "model-good").containsEntry("max_tokens", 256);
        assertThat(lastAuth.get("good")).isEqualTo("Bearer key-g");
        List<?> messages = (List<?>) body.get("messages");
        assertThat(messages).extracting(m -> ((Map<?, ?>) m).get("role"))
                .isEqualTo(List.of("system", "user", "assistant", "user"));

        // Both failing providers are cooling down now: only "good" is called.
        router.reply("s", List.of(), "again");
        assertThat(hits("limited")).isEqualTo(1);
        assertThat(hits("broken")).isEqualTo(1);
        assertThat(hits("good")).isEqualTo(2);
        assertThat(router.status()).filteredOn(r -> r.get("name").equals("limited"))
                .singleElement().satisfies(r -> {
                    assertThat(r.get("available")).isEqualTo(false);
                    assertThat(r.get("last_error")).isEqualTo("HTTP 429");
                });

        // 5xx cool-down (30s) is over before the Retry-After of 120s.
        clock.advance(Duration.ofSeconds(31));
        router.reply("s", List.of(), "again");
        assertThat(hits("broken")).isEqualTo(2);
        assertThat(hits("limited")).isEqualTo(1);

        clock.advance(Duration.ofSeconds(90));
        router.reply("s", List.of(), "again");
        assertThat(hits("limited")).isEqualTo(2);
    }

    @Test
    void returnsEmptyWhenEveryProviderFailsAndHandlesContentParts() {
        AiChatRouter failing = router(provider("badkey", "k"), provider("empty", "k"));
        assertThat(failing.reply("s", List.of(), "q")).isEmpty();
        // Empty replies don't bench the provider; bad keys do.
        assertThat(failing.reply("s", List.of(), "q")).isEmpty();
        assertThat(hits("badkey")).isEqualTo(1);
        assertThat(hits("empty")).isEqualTo(2);

        AiChatRouter parts = router(provider("parts", null));
        assertThat(parts.reply("s", List.of(), "q")).get()
                .satisfies(r -> assertThat(r.text()).isEqualTo("Part one. Part two."));
        assertThat(lastAuth.get("parts")).isNull();
    }

    @Test
    void noProvidersMeansDisabled() {
        AiChatRouter none = new AiChatRouter(CFG, List.of(), clock);
        assertThat(none.enabled()).isFalse();
        assertThat(none.reply("s", List.of(), "q")).isEmpty();
    }

    @Test
    void providersWithoutKeysAreLeftOutOfTheChain() {
        AiProvider noKey = new AiProvider("openai", true, "http://localhost", "", "m", true, "");
        AiProvider local = new AiProvider("openai", true, "http://localhost:1/v1", "", "m", false, "");
        AiProvider off = new AiProvider("openai", false, "http://localhost", "k", "m", true, "");
        var cfg = new PreCareProperties.Ai(true, List.of("nokey", "local", "off"), Duration.ofSeconds(1),
                Duration.ofSeconds(2), 64, 0.3, true, Map.of("nokey", noKey, "local", local, "off", off));
        AiChatRouter router = new AiChatRouter(new PreCareProperties(null, null, null, null, cfg, null, "UTC"));
        assertThat(router.status()).extracting(r -> r.get("name") + ":" + r.get("available"))
                .containsExactly("local:true", "nokey:false", "off:false");
    }

    // --- helpers ---

    private AiChatRouter router(ChatProvider... providers) {
        return new AiChatRouter(CFG, List.of(providers), clock);
    }

    private ChatProvider provider(String name, String key) {
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/" + name + "/v1/";
        return new OpenAiCompatibleProvider(name,
                new AiProvider("openai", true, base, key == null ? "" : key, "model-" + name, key != null, ""),
                Duration.ofSeconds(5));
    }

    private int hits(String name) {
        return hits.getOrDefault(name, new AtomicInteger()).get();
    }

    private interface Handler {
        void handle(HttpExchange ex) throws IOException;
    }

    private void route(String name, Handler handler) {
        server.createContext("/" + name + "/v1/chat/completions", ex -> {
            hits.computeIfAbsent(name, k -> new AtomicInteger()).incrementAndGet();
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth != null) {
                lastAuth.put(name, auth);
            }
            lastBody.put(name, Json.readMap(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            handler.handle(ex);
        });
    }

    private static void respond(HttpExchange ex, int status, String body, String retryAfter) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        if (retryAfter != null) {
            ex.getResponseHeaders().add("Retry-After", retryAfter);
        }
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-14T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}

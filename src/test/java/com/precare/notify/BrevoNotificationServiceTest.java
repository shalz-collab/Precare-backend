package com.precare.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.precare.common.Json;
import com.sun.net.httpserver.HttpServer;

class BrevoNotificationServiceTest {

    private HttpServer server;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> apiKey = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> contentLength = new AtomicReference<>();

    private String startFakeBrevo(int status, String reply) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            apiKey.set(exchange.getRequestHeaders().getFirst("api-key"));
            contentLength.set(exchange.getRequestHeaders().getFirst("Content-Length"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private BrevoNotificationService service(String baseUrl, LoggingNotificationService fallback) {
        return new BrevoNotificationService(fallback, " test-key ", baseUrl, "care@example.com", "PreCare");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsTransactionalEmailThroughBrevoApi() throws Exception {
        String base = startFakeBrevo(201, "{\"messageId\":\"<abc@smtp-relay>\"}");

        service(base, Mockito.mock(LoggingNotificationService.class))
                .sendEmail("mother@example.com", "Reset your PreCare password", "Your code is 123456.\nThanks");

        assertThat(path.get()).isEqualTo("POST /v3/smtp/email");
        assertThat(apiKey.get()).isEqualTo("test-key");
        assertThat(contentLength.get()).as("sent with Content-Length, not chunked").isNotBlank();
        Map<String, Object> sent = Json.readMap(body.get());
        assertThat((Map<String, Object>) sent.get("sender")).containsEntry("email", "care@example.com")
                .containsEntry("name", "PreCare");
        assertThat((List<Map<String, Object>>) sent.get("to")).containsExactly(Map.of("email", "mother@example.com"));
        assertThat(sent).containsEntry("subject", "Reset your PreCare password")
                .containsEntry("textContent", "Your code is 123456.\nThanks");
        assertThat((String) sent.get("htmlContent")).contains(">123456</span>").contains("<br>");
    }

    @Test
    void providerErrorsAreLoggedNotThrown() throws Exception {
        String base = startFakeBrevo(401, "{\"code\":\"unauthorized\",\"message\":\"Key not found\"}");
        service(base, Mockito.mock(LoggingNotificationService.class)).sendEmail("a@example.com", "s", "b");
        assertThat(path.get()).isEqualTo("POST /v3/smtp/email");

        // Unreachable provider: also no exception, so the reset endpoint still answers.
        stop();
        server = null;
        service(base, Mockito.mock(LoggingNotificationService.class)).sendEmail("a@example.com", "s", "b");
    }

    @Test
    void smsAndPushStayWithTheLoggingService() {
        LoggingNotificationService fallback = Mockito.mock(LoggingNotificationService.class);
        BrevoNotificationService brevo = service("http://127.0.0.1:9", fallback);
        brevo.sendSms(List.of("+911234567890"), "hello");
        brevo.pushToUser(7L, "t", "b");
        Mockito.verify(fallback).sendSms(List.of("+911234567890"), "hello");
        Mockito.verify(fallback).pushToUser(7L, "t", "b");
    }

    @Test
    void requiresAVerifiedSenderAddress() {
        assertThatThrownBy(() -> new BrevoNotificationService(Mockito.mock(LoggingNotificationService.class),
                "key", "http://127.0.0.1:9", " ", "PreCare"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PRECARE_MAIL_FROM");
    }

    @Test
    void htmlEscapesTextAndHighlightsCodes() {
        assertThat(BrevoNotificationService.html("<b>x</b> 654321"))
                .contains("&lt;b&gt;x&lt;/b&gt;").contains(">654321</span>");
    }
}

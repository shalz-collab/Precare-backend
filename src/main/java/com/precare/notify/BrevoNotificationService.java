package com.precare.notify;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.HtmlUtils;

/**
 * Sends e-mail (password-reset codes) through Brevo's transactional e-mail HTTP API. HTTPS, not
 * SMTP, because free hosts such as Render block outbound SMTP ports. Active only when
 * {@code BREVO_API_KEY} is set; SMS and push still go to {@link LoggingNotificationService}.
 */
@Service
@Primary
@ConditionalOnExpression("!'${precare.mail.brevo.api-key:}'.isBlank()")
public class BrevoNotificationService implements NotificationService {

    private static final Logger log = LoggerFactory.getLogger(BrevoNotificationService.class);

    private final LoggingNotificationService fallback;
    private final RestClient http;
    private final String fromAddress;
    private final String fromName;

    public BrevoNotificationService(LoggingNotificationService fallback,
                                    @Value("${precare.mail.brevo.api-key}") String apiKey,
                                    @Value("${precare.mail.brevo.base-url:https://api.brevo.com}") String baseUrl,
                                    @Value("${precare.mail.from-address:}") String fromAddress,
                                    @Value("${precare.mail.from-name:PreCare}") String fromName) {
        if (fromAddress == null || fromAddress.isBlank()) {
            throw new IllegalStateException("PRECARE_MAIL_FROM must be set to a sender verified in Brevo "
                    + "when BREVO_API_KEY is set");
        }
        this.fallback = fallback;
        this.fromAddress = fromAddress.trim();
        this.fromName = fromName == null || fromName.isBlank() ? "PreCare" : fromName.trim();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder()
                // Buffered so the request carries Content-Length instead of a chunked body.
                .requestFactory(new BufferingClientHttpRequestFactory(factory))
                .baseUrl(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl)
                .defaultHeader("api-key", apiKey.trim())
                .defaultHeader("accept", MediaType.APPLICATION_JSON_VALUE)
                .build();
        log.info("[notify] e-mail via Brevo, sender {}", maskedSender());
    }

    @Override
    public void sendEmail(String to, String subject, String body) {
        Map<String, Object> request = Map.of(
                "sender", Map.of("name", fromName, "email", fromAddress),
                "to", List.of(Map.of("email", to)),
                "subject", subject,
                "textContent", body,
                "htmlContent", html(body));
        try {
            http.post().uri("/v3/smtp/email")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .toBodilessEntity();
            log.info("[notify] e-mail sent via Brevo, subject='{}'", subject);
        } catch (RestClientResponseException e) {
            // Never log the body we sent (it may hold a reset code); Brevo's reply says what's wrong.
            log.error("[notify] Brevo rejected e-mail '{}': HTTP {} {}", subject, e.getStatusCode().value(),
                    e.getResponseBodyAsString());
        } catch (RestClientException e) {
            log.error("[notify] Brevo unreachable for e-mail '{}': {}", subject, e.getMessage());
        }
    }

    @Override
    public void sendSms(List<String> phoneNumbers, String message) {
        fallback.sendSms(phoneNumbers, message);
    }

    @Override
    public void pushToUser(Long userId, String title, String body) {
        fallback.pushToUser(userId, title, body);
    }

    /** Plain text as simple HTML; 6-digit codes are shown large so they're easy to read on a phone. */
    static String html(String text) {
        String escaped = HtmlUtils.htmlEscape(text).replace("\n", "<br>");
        escaped = escaped.replaceAll("\\b(\\d{6})\\b",
                "<span style=\"font-size:28px;font-weight:bold;letter-spacing:4px\">$1</span>");
        return "<div style=\"font-family:Arial,sans-serif;font-size:15px;line-height:1.5;color:#222\">"
                + "<p style=\"font-size:18px;font-weight:bold;color:#ff2d6a\">PreCare</p><p>" + escaped
                + "</p></div>";
    }

    private String maskedSender() {
        int at = fromAddress.indexOf('@');
        return at > 1 ? fromAddress.charAt(0) + "***" + fromAddress.substring(at) : "***";
    }
}

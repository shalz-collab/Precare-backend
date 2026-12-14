package com.precare.maya;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.precare.ai.AiChatRouter;
import com.precare.ai.ChatProvider;
import com.precare.auth.Repositories.UserRepository;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.config.PreCareProperties;
import com.precare.health.HealthMetricRepository;
import com.precare.reports.Report;
import com.precare.reports.ReportRepository;

/**
 * Ask Maya. Order of answers: curated topic rules → greeting → AI provider chain (free models
 * first, see {@link AiChatRouter}) → generic prompt. Not transactional on purpose: the LLM call must not hold a database transaction open.
 */
@Service
public class MayaService {

    static final String NON_HEALTH_REPLY =
            "I don't know the answer for you provided. I only assisted you through the health related questions.";
    private static final int MAX_MESSAGE_CHARS = 2000;

    private final MayaMessage.Repository messages;
    private final UserRepository users;
    private final ReportRepository reports;
    private final HealthMetricRepository metrics;
    private final AiChatRouter ai;
    private final boolean shareHealthContext;
    private final ZoneId zone;

    public MayaService(MayaMessage.Repository messages, UserRepository users, ReportRepository reports,
                       HealthMetricRepository metrics, AiChatRouter ai, PreCareProperties props) {
        this.messages = messages;
        this.users = users;
        this.reports = reports;
        this.metrics = metrics;
        this.ai = ai;
        this.shareHealthContext = props.ai() != null && props.ai().shareHealthContext();
        this.zone = ZoneId.of(props.timezone());
    }

    /** {@code answeredBy} is "rules" or the AI provider's name. */
    public record ChatResult(String reply, String latestRisk, String answeredBy) {
    }

    public ChatResult chat(Long userId, String rawMessage) {
        String message = rawMessage == null ? "" : rawMessage.strip();
        if (message.isEmpty()) {
            throw ApiException.badRequest("message must not be empty");
        }
        if (message.length() > MAX_MESSAGE_CHARS) {
            throw ApiException.badRequest("message is too long (max " + MAX_MESSAGE_CHARS + " characters)");
        }
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        String latestRisk = reports.findFirstByUserIdOrderByCreatedAtDesc(userId).map(Report::getRiskLevel).orElse(null);

        List<MayaMessage> recent = recent(userId, 10);
        messages.save(new MayaMessage(userId, "user", message));

        String answeredBy = "rules";
        String reply = MayaRules.topicReply(message).orElse(null);
        if (reply == null && MayaRules.isGreeting(message)) {
            reply = MayaRules.greeting(user.firstName());
        }
        if (reply == null) {
            var fromAi = ai.reply(systemPrompt(userId, latestRisk), toTurns(recent), message);
            if (fromAi.isPresent()) {
                reply = fromAi.get().text();
                answeredBy = fromAi.get().provider();
            }
        }
        if (reply == null) {
            reply = MayaRules.generic(user.firstName());
        }

        messages.save(new MayaMessage(userId, "assistant", reply));
        return new ChatResult(reply, latestRisk == null ? "N/A" : latestRisk, answeredBy);
    }

    /** Latest {@code limit} messages, oldest first. */
    public List<MayaMessage> recent(Long userId, int limit) {
        List<MayaMessage> rows = new ArrayList<>(
                messages.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, limit)));
        Collections.reverse(rows);
        return rows;
    }

    public Map<String, List<MayaMessage>> grouped(Long userId, int limit) {
        LocalDate today = LocalDate.now(zone);
        Map<String, List<MayaMessage>> out = new LinkedHashMap<>();
        out.put("today", new ArrayList<>());
        out.put("yesterday", new ArrayList<>());
        out.put("earlier", new ArrayList<>());
        for (MayaMessage m : recent(userId, limit)) {
            LocalDate d = m.getCreatedAt().atZone(zone).toLocalDate();
            String bucket = d.equals(today) ? "today" : d.equals(today.minusDays(1)) ? "yesterday" : "earlier";
            out.get(bucket).add(m);
        }
        return out;
    }

    private String systemPrompt(Long userId, String latestRisk) {
        if (!shareHealthContext) {
            latestRisk = null;
        }
        String vitals = !shareHealthContext ? "Not shared with this assistant." : metrics.findFirstByUserIdOrderByCreatedAtDesc(userId)
                .map(m -> String.format(Locale.ROOT,
                        "Hemoglobin: %.1f g/dL, BP: %d/%d mmHg, Glucose: %.0f mg/dL, Weight: %.1f kg",
                        m.getHemoglobin(), m.getSystolicBp(), m.getDiastolicBp(), m.getBloodGlucose(), m.getWeightKg()))
                .orElse("No recent vitals uploaded.");
        return """
                You are Maya, a caring pregnancy health assistant inside the PreCare app.

                Rules:
                - Only answer pregnancy and health related topics.
                - If the user asks about a non-health topic, reply exactly:
                  "%s"
                - Never provide a medical diagnosis.
                - If symptoms are severe (heavy bleeding, fainting, severe pain, high fever), advise emergency care immediately.
                - Be empathetic, concise, and action-oriented; keep answers under 150 words.
                - Suggest next steps (upload report, book appointment, emergency) when helpful.

                Context:
                Latest report risk: %s
                Latest vitals: %s
                """.formatted(NON_HEALTH_REPLY, latestRisk == null ? "N/A" : latestRisk, vitals);
    }

    private static List<ChatProvider.Turn> toTurns(List<MayaMessage> rows) {
        return rows.stream().map(m -> new ChatProvider.Turn(!"assistant".equals(m.getRole()), m.getContent()))
                .toList();
    }
}

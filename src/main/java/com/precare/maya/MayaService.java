package com.precare.maya;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.precare.ai.AiChatRouter;
import com.precare.ai.ChatProvider;
import com.precare.auth.Repositories.UserRepository;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.common.Json;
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
        Report latest = reports.findFirstByUserIdOrderByCreatedAtDesc(userId).orElse(null);
        String latestRisk = latest == null ? null : latest.getRiskLevel();

        List<MayaMessage> recent = recent(userId, 10);
        messages.save(new MayaMessage(userId, "user", message));

        String answeredBy = "rules";
        String reply = null;
        // "Is MY hemoglobin low?" needs her own numbers: let the AI (which sees them) answer first.
        // The topic rules are generic, so they go first only for general questions.
        boolean personal = PERSONAL.matcher(message.toLowerCase(Locale.ROOT)).find();
        if (personal && !MayaRules.isEmergency(message)) {
            var fromAi = ai.reply(systemPrompt(userId, latestRisk, latest), toTurns(recent), message);
            if (fromAi.isPresent()) {
                reply = fromAi.get().text();
                answeredBy = fromAi.get().provider();
            }
        }
        if (reply == null) {
            reply = MayaRules.topicReply(message)
                    .map(topic -> personal ? personalNote(message, latest).map(n -> n + "\n\n" + topic).orElse(topic) : topic)
                    .orElse(null);
        }
        if (reply == null && MayaRules.isGreeting(message)) {
            reply = MayaRules.greeting(user.firstName());
        }
        if (reply == null && !personal) {
            var fromAi = ai.reply(systemPrompt(userId, latestRisk, latest), toTurns(recent), message);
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

    /** Words that make a question about the user's own results rather than general advice. */
    private static final Pattern PERSONAL = Pattern.compile("\\b(my|mine|am i|do i|is it normal for me|my report)\\b");

    /** Report indicator names to quote for each topic of a personal question. */
    private static final Map<Pattern, List<String>> TOPIC_INDICATORS = Map.of(
            Pattern.compile("\\b(hemoglobin|hb|anemi[ac]|anaemi[ac]|iron)\\b"), List.of("Hemoglobin"),
            Pattern.compile("\\b(bp|blood pressure|hypertension|preeclampsia)\\b"), List.of("Blood Pressure", "Urine Protein"),
            Pattern.compile("\\b(sugar|glucose|diabetes|gdm)\\b"), List.of("Blood Sugar", "Blood Glucose"),
            Pattern.compile("\\b(thyroid|tsh)\\b"), List.of("TSH"),
            Pattern.compile("\\b(platelets?)\\b"), List.of("Platelet"),
            Pattern.compile("\\b(heart ?rate|fhr|baby'?s heart)\\b"), List.of("Fetal Heart Rate"));

    /**
     * For a personal question answered by the topic rules: one line quoting the matching values from
     * her latest report, so "is my hemoglobin low?" gets her number, not only general advice.
     */
    private Optional<String> personalNote(String message, Report latest) {
        if (latest == null || !shareHealthContext) {
            return Optional.empty();
        }
        String msg = message.toLowerCase(Locale.ROOT);
        List<String> wanted = TOPIC_INDICATORS.entrySet().stream()
                .filter(e -> e.getKey().matcher(msg).find())
                .flatMap(e -> e.getValue().stream())
                .toList();
        if (wanted.isEmpty()) {
            return Optional.empty();
        }
        List<String> lines = new ArrayList<>();
        for (Map<String, Object> ind : Json.readList(latest.getIndicators())) {
            String name = String.valueOf(ind.get("name"));
            if (wanted.stream().noneMatch(name::startsWith)) {
                continue;
            }
            boolean abnormal = "abnormal".equals(ind.get("status"));
            lines.add("• **%s**: %s (normal %s) — %s".formatted(name, ind.get("value"), ind.get("normal_range"),
                    abnormal ? "**outside the normal range**" : "within the normal range"));
        }
        if (lines.isEmpty()) {
            return Optional.of("I couldn't find that value in your latest report (" + latest.getFilename()
                    + "). Here is general guidance:");
        }
        return Optional.of("📋 **From your latest report** (" + latest.getFilename() + "):\n" + String.join("\n", lines)
                + "\n\nPlease discuss these results with your doctor. General guidance:");
    }

    private String systemPrompt(Long userId, String latestRisk, Report latest) {
        if (!shareHealthContext) {
            latestRisk = null;
        }
        String reportValues = !shareHealthContext || latest == null ? "None."
                : Json.readList(latest.getIndicators()).stream()
                        .map(i -> "%s: %s (normal %s, %s)".formatted(i.get("name"), i.get("value"),
                                i.get("normal_range"), i.get("status")))
                        .reduce((a, b) -> a + "; " + b).orElse("No measurements found.");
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
                Latest report values: %s
                Latest vitals: %s
                """.formatted(NON_HEALTH_REPLY, latestRisk == null ? "N/A" : latestRisk, reportValues, vitals);
    }

    private static List<ChatProvider.Turn> toTurns(List<MayaMessage> rows) {
        return rows.stream().map(m -> new ChatProvider.Turn(!"assistant".equals(m.getRole()), m.getContent()))
                .toList();
    }
}

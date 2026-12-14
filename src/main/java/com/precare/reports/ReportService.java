package com.precare.reports;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.precare.agent.AgentActionLogRepository;
import com.precare.appointments.Appointment;
import com.precare.appointments.AppointmentService;
import com.precare.appointments.Repos.AppointmentRepository;
import com.precare.auth.AuthService;
import com.precare.auth.Repositories.UserRepository;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.common.Json;
import com.precare.config.PreCareProperties;
import com.precare.emergency.Emergency;
import com.precare.emergency.EmergencyService;
import com.precare.security.CurrentUser;
import com.precare.triage.TriageEngine;
import com.precare.triage.TriageEngine.Assessment;

/**
 * The agentic report pipeline: store → extract text → validate it is a pregnancy report →
 * triage → act (GOOD: offer routine booking, WARNING: auto-schedule nearest doctor pending
 * confirmation, DANGER: start emergency protocol) → audit every step.
 */
@Service
public class ReportService {

    public static final String INVALID_DOCUMENT = "Invalid Document: The uploaded file does not contain recognized "
            + "pregnancy or maternal health parameters. Please upload an actual maternal health lab report, blood test, "
            + "or ultrasound scan.";

    private static final Pattern STRUCT_BP = Pattern.compile("(\\b\\d{2,3}\\s*/\\s*\\d{2,3}\\b)");
    private static final Pattern STRUCT_HB = Pattern.compile("(?:hemoglobin|hb)\\s*[:=-]?\\s*(\\d+(?:\\.\\d+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern STRUCT_PROTEIN = Pattern.compile(
            "protein(?:uria)?\\s*[:=-]?\\s*(positive|negative|present|absent)", Pattern.CASE_INSENSITIVE);

    private final ReportRepository reports;
    private final UserRepository users;
    private final AppointmentRepository appointments;
    private final AgentActionLogRepository agentLog;
    private final FileStorage storage;
    private final TextExtractionService extractor;
    private final TriageEngine triage;
    private final AppointmentService appointmentService;
    private final EmergencyService emergencyService;
    private final AuthService auth;
    private final long maxUploadBytes;

    public ReportService(ReportRepository reports, UserRepository users, AppointmentRepository appointments,
                         AgentActionLogRepository agentLog, FileStorage storage, TextExtractionService extractor,
                         TriageEngine triage, AppointmentService appointmentService, EmergencyService emergencyService,
                         AuthService auth, PreCareProperties props) {
        this.reports = reports;
        this.users = users;
        this.appointments = appointments;
        this.agentLog = agentLog;
        this.storage = storage;
        this.extractor = extractor;
        this.triage = triage;
        this.appointmentService = appointmentService;
        this.emergencyService = emergencyService;
        this.auth = auth;
        this.maxUploadBytes = props.storage().maxUploadBytes();
    }

    // ------------------------------------------------------------------------------ upload

    @Transactional
    public Map<String, Object> upload(CurrentUser me, MultipartFile file, String userPublicId, String patientNameHint,
                                      Double lat, Double lon) {
        User user = resolveTarget(me, userPublicId);

        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("Uploaded file is empty");
        }
        if (file.getSize() > maxUploadBytes) {
            throw new ApiException(org.springframework.http.HttpStatus.CONTENT_TOO_LARGE, "Uploaded file is too large.");
        }
        String original = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "report" : file.getOriginalFilename();
        String ext = extension(original);
        if (!TextExtractionService.ALLOWED_EXTENSIONS.contains(ext)) {
            throw ApiException.badRequest("Unsupported file type. Please upload a PDF, Word document (.docx), or Image.");
        }

        String key;
        try (InputStream in = file.getInputStream()) {
            key = storage.store(in, ext);
        } catch (IOException e) {
            throw new ApiException(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the file");
        }

        String text;
        try {
            text = extractor.extract(storage.resolve(key), ext);
            if (!triage.isPregnancyMedicalReport(text, original)) {
                throw ApiException.badRequest(INVALID_DOCUMENT);
            }
        } catch (RuntimeException e) {
            storage.delete(key); // never keep files we rejected
            throw e;
        }

        String fallbackName = notBlank(patientNameHint) ? patientNameHint.trim() : user.getFullName();
        Assessment risk = triage.analyze(text, original, fallbackName);

        Report report = new Report();
        report.setUserId(user.getId());
        report.setPatientName(risk.patientName());
        report.setAge(risk.age());
        report.setFilename(original);
        report.setContentType(file.getContentType());
        report.setStorageKey(key);
        report.setExtractedText(text);
        report.setStructuredData(Json.write(structuredData(text, risk)));
        report.setIndicators(Json.write(risk.indicatorMaps()));
        report.setKeySignals(Json.write(risk.keySignals()));
        report.setRiskLevel(toStoredLevel(risk.risk()));
        report.setRiskScore(risk.score());
        report.setAiAnalysis(risk.reason());
        report.setRecommendation(risk.recommendation());
        reports.save(report);

        agentLog.log(report.getId(), "PERCEPTION", "TEXT_EXTRACTED",
                Map.of("characters", text.length(), "indicators", risk.indicators().size()));
        agentLog.log(report.getId(), "REASONING", risk.risk().name(),
                Map.of("score", risk.score(), "key_signals", risk.keySignals()));

        Map<String, Object> outcome = act(report, user, risk, lat, lon);
        report.setAutoActions(Json.write(outcome.get("auto_actions")));
        agentLog.log(report.getId(), "ACTING", report.getRiskLevel(), outcome);

        Map<String, Object> analysis = new LinkedHashMap<>();
        analysis.put("extracted_text", text);
        analysis.put("structured_data", Json.readMap(report.getStructuredData()));
        analysis.put("indicators", risk.indicatorMaps());
        analysis.put("risk_level", report.getRiskLevel());
        analysis.put("confidence", risk.score());
        analysis.put("reasoning", risk.reason());
        analysis.put("recommendation", risk.recommendation());
        analysis.put("key_signals", risk.keySignals());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "processed");
        out.put("report_id", report.getPublicId());
        out.put("id", report.getPublicId());
        out.put("user_id", user.getPublicId());
        out.put("patient_name", report.getPatientName());
        out.put("age", report.getAge());
        out.put("filename", original);
        out.put("risk_level", report.getRiskLevel());
        out.put("confidence", risk.score());
        out.put("reasoning", risk.reason());
        out.put("recommendation", risk.recommendation());
        out.put("indicators", risk.indicatorMaps());
        out.put("requires_confirmation", report.isRequiresConfirmation());
        out.put("confirmation_status", report.getConfirmationStatus());
        out.put("auto_actions", outcome.get("auto_actions"));
        out.put("report_analysis", analysis);
        out.put("outcome", outcome);
        out.put("created_at", report.getCreatedAt());
        return out;
    }

    private Map<String, Object> act(Report report, User user, Assessment risk, Double lat, Double lon) {
        Map<String, Object> outcome = new LinkedHashMap<>();
        Map<String, Object> actions = new LinkedHashMap<>();
        switch (risk.risk()) {
            case FINE -> {
                report.setRequiresConfirmation(true);
                report.setConfirmationStatus("PENDING_USER");
                outcome.put("type", Report.GOOD);
                outcome.put("message", "Do you want to book a routine appointment?");
                actions.put("appointment_auto_booked", false);
                actions.put("emergency_triggered", false);
            }
            case MODERATE -> {
                // Same lead time as the original backend: 18-26 hours depending on the report.
                Duration lead = Duration.ofHours(18 + (report.getId() % 5) * 2);
                Appointment a = appointmentService.scheduleNearest(user.getId(), report.getId(), report.getPatientName(),
                        false, "Auto-scheduled due to warning indicators. Awaiting user confirmation.", lat, lon, lead);
                report.setRequiresConfirmation(true);
                report.setConfirmationStatus("PENDING_USER");
                outcome.put("type", Report.WARNING);
                outcome.put("message", "Nearest doctor auto-scheduled. Please confirm appointment.");
                actions.put("appointment_auto_booked", true);
                actions.put("appointment_id", a.getPublicId());
                actions.put("doctor", a.getDoctorName());
                actions.put("hospital", a.getHospitalName());
                actions.put("appointment_time", a.getAppointmentTime().toString());
                actions.put("status", a.getStatus());
            }
            case DANGER -> {
                String severity = risk.score() >= 0.9 ? "CRITICAL" : "SEVERE";
                Emergency e = emergencyService.trigger(user, report.getId(), severity,
                        lat != null && lon != null ? lat + "," + lon : null,
                        "Emergency triggered automatically for danger risk.");
                Appointment a = appointmentService.scheduleNearest(user.getId(), report.getId(), report.getPatientName(),
                        true, "Urgent consultation booked automatically for danger risk.", lat, lon, Duration.ofHours(1));
                report.setRequiresConfirmation(false);
                report.setConfirmationStatus("AUTO_EXECUTED");
                outcome.put("type", Report.DANGER);
                outcome.put("message", "Emergency protocol triggered immediately.");
                actions.put("emergency_id", e.getPublicId());
                actions.put("ambulance", e.getAmbulanceStatus());
                actions.put("eta_minutes", e.getEtaMinutes());
                actions.put("doctor_alerted", e.isDoctorAlerted());
                actions.put("family_alerted", e.isFamilyAlerted());
                actions.put("appointment_id", a.getPublicId());
                actions.put("doctor", a.getDoctorName());
                actions.put("hospital", a.getHospitalName());
            }
        }
        outcome.put("auto_actions", actions);
        return outcome;
    }

    // ------------------------------------------------------------------------------ queries & actions

    @Transactional(readOnly = true)
    public Report load(CurrentUser me, String reportPublicId) {
        Report r = reports.findByPublicId(reportPublicId).orElseThrow(() -> ApiException.notFound("Report not found"));
        me.assertCanAccess(r.getUserId());
        return r;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(CurrentUser me, String reportPublicId) {
        Report r = load(me, reportPublicId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("report_id", r.getPublicId());
        m.put("id", r.getPublicId());
        m.put("user_id", users.findById(r.getUserId()).map(User::getPublicId).orElse(null));
        m.put("patient_name", r.getPatientName());
        m.put("age", r.getAge());
        m.put("filename", r.getFilename());
        m.put("extracted_text", r.getExtractedText());
        m.put("structured_data", Json.readMap(r.getStructuredData()));
        m.put("indicators", Json.readList(r.getIndicators()));
        m.put("key_signals", Json.readAny(r.getKeySignals()));
        m.put("risk_level", r.getRiskLevel());
        m.put("confidence", r.getRiskScore());
        m.put("reasoning", r.getAiAnalysis());
        m.put("recommendation", r.getRecommendation());
        m.put("auto_actions", Json.readMap(r.getAutoActions()));
        m.put("requires_confirmation", r.isRequiresConfirmation());
        m.put("confirmation_status", r.getConfirmationStatus());
        m.put("created_at", r.getCreatedAt());
        return m;
    }

    /** User accepts or declines the agent's proposed action (routine booking or auto-scheduled visit). */
    @Transactional
    public Map<String, Object> confirm(CurrentUser me, String reportPublicId, boolean confirm) {
        Report r = load(me, reportPublicId);
        r.setConfirmationStatus(confirm ? "CONFIRMED" : "DENIED");
        r.setRequiresConfirmation(false);
        appointments.findFirstByReportId(r.getId()).ifPresent(a -> {
            if (Appointment.PENDING_CONFIRMATION.equals(a.getStatus())) {
                a.setStatus(confirm ? Appointment.CONFIRMED : Appointment.CANCELLED);
            }
        });
        agentLog.log(r.getId(), "FEEDBACK", "USER_CONFIRMATION", Map.of("confirmed", confirm));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "success");
        out.put("report_id", r.getPublicId());
        out.put("confirmation_status", r.getConfirmationStatus());
        out.put("message", confirm ? "Action confirmed successfully." : "Action denied successfully.");
        return out;
    }

    @Transactional
    public Map<String, Object> reExtract(CurrentUser me, String reportPublicId) {
        Report r = load(me, reportPublicId);
        String text = extractor.extract(storage.resolve(r.getStorageKey()), extension(r.getStorageKey()));
        Assessment a = triage.analyze(text, r.getFilename(), r.getPatientName());
        r.setExtractedText(text);
        r.setStructuredData(Json.write(structuredData(text, a)));
        r.setIndicators(Json.write(a.indicatorMaps()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("report_id", r.getPublicId());
        out.put("extracted_text", text);
        out.put("structured_data", Json.readMap(r.getStructuredData()));
        return out;
    }

    /** Re-runs triage on the stored text (or on text supplied by the client). Does not trigger actions. */
    @Transactional
    public Map<String, Object> reanalyze(CurrentUser me, String reportPublicId, String overrideText) {
        Report r = load(me, reportPublicId);
        String text = notBlank(overrideText) ? overrideText : r.getExtractedText();
        if (!notBlank(text)) {
            throw ApiException.badRequest("No text available for analysis");
        }
        Assessment a = triage.analyze(text, r.getFilename(), r.getPatientName());
        r.setRiskLevel(toStoredLevel(a.risk()));
        r.setRiskScore(a.score());
        r.setAiAnalysis(a.reason());
        r.setRecommendation(a.recommendation());
        r.setIndicators(Json.write(a.indicatorMaps()));
        r.setKeySignals(Json.write(a.keySignals()));
        agentLog.log(r.getId(), "REASONING", a.risk().name(), Map.of("score", a.score(), "trigger", "manual_reanalysis"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("report_id", r.getPublicId());
        out.put("risk_level", r.getRiskLevel());
        out.put("confidence", a.score());
        out.put("reasoning", a.reason());
        out.put("recommendation", a.recommendation());
        out.put("key_signals", a.keySignals());
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listForUser(CurrentUser me, String userPublicId) {
        User user = resolveTarget(me, userPublicId);
        List<Map<String, Object>> items = reports.findByUserIdOrderByCreatedAtDesc(user.getId()).stream()
                .map(this::summary).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", user.getPublicId());
        out.put("count", items.size());
        out.put("reports", items);
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listAll(int limit) {
        List<Map<String, Object>> items = reports.findAllByOrderByCreatedAtDesc(PageRequest.of(0, limit)).stream()
                .map(r -> {
                    Map<String, Object> m = summary(r);
                    m.put("user_id", users.findById(r.getUserId()).map(User::getPublicId).orElse(null));
                    return m;
                }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", items.size());
        out.put("reports", items);
        return out;
    }

    private Map<String, Object> summary(Report r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("report_id", r.getPublicId());
        m.put("id", r.getPublicId());
        m.put("filename", r.getFilename());
        m.put("patient_name", r.getPatientName());
        m.put("risk_level", r.getRiskLevel());
        m.put("confidence", r.getRiskScore());
        m.put("confirmation_status", r.getConfirmationStatus());
        m.put("created_at", r.getCreatedAt());
        return m;
    }

    private User resolveTarget(CurrentUser me, String userPublicId) {
        if (!notBlank(userPublicId) || userPublicId.equals(me.publicId())) {
            return auth.getUser(me.id());
        }
        User target = auth.getByPublicId(userPublicId);
        me.assertCanAccess(target.getId());
        return target;
    }

    // ------------------------------------------------------------------------------ helpers

    /** Original API vocabulary: triage FINE/MODERATE/DANGER is stored as GOOD/WARNING/DANGER. */
    public static String toStoredLevel(TriageEngine.Risk risk) {
        return switch (risk) {
            case FINE -> Report.GOOD;
            case MODERATE -> Report.WARNING;
            case DANGER -> Report.DANGER;
        };
    }

    static Map<String, Object> structuredData(String text, Assessment risk) {
        Map<String, Object> out = new LinkedHashMap<>();
        Matcher bp = STRUCT_BP.matcher(text);
        if (bp.find()) {
            out.put("bp", bp.group(1).replace(" ", ""));
        }
        Matcher hb = STRUCT_HB.matcher(text);
        if (hb.find()) {
            out.put("hemoglobin", hb.group(1));
        }
        Matcher protein = STRUCT_PROTEIN.matcher(text);
        if (protein.find()) {
            out.put("protein", protein.group(1).toLowerCase(Locale.ROOT));
        }
        for (TriageEngine.Indicator ind : risk.indicators()) {
            String k = ind.name().toLowerCase(Locale.ROOT).replace(" ", "_").replace("(", "").replace(")", "")
                    .replace("/", "_");
            out.put(k, ind.value());
        }
        if (risk.age() != null) {
            out.put("age", String.valueOf(risk.age()));
        }
        return out;
    }

    static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot).toLowerCase(Locale.ROOT) : "";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}

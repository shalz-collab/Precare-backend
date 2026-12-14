package com.precare.agent;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.precare.appointments.AppointmentService;
import com.precare.appointments.Repos.AppointmentRepository;
import com.precare.auth.Repositories.UserRepository;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.common.Json;
import com.precare.emergency.EmergencyService;
import com.precare.reports.Report;
import com.precare.reports.ReportService;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@RestController
@Tag(name = "Agent & AI")
public class AgentController {

    public record AnalyzeRiskRequest(@NotBlank String reportId, String text) {
    }

    public record PlanRequest(String userId, @NotBlank String riskLevel, @NotBlank String reportId) {
    }

    public record AgentConfirmRequest(@NotBlank String reportId, @NotNull Boolean actionTaken) {
    }

    private final ReportService reports;
    private final AppointmentService appointmentService;
    private final AppointmentRepository appointments;
    private final EmergencyService emergencies;
    private final UserRepository users;
    private final AgentActionLogRepository agentLog;

    public AgentController(ReportService reports, AppointmentService appointmentService,
                           AppointmentRepository appointments, EmergencyService emergencies, UserRepository users,
                           AgentActionLogRepository agentLog) {
        this.reports = reports;
        this.appointmentService = appointmentService;
        this.appointments = appointments;
        this.emergencies = emergencies;
        this.users = users;
        this.agentLog = agentLog;
    }

    @PostMapping("/ai/analyze-risk")
    public Map<String, Object> analyzeRisk(@AuthenticationPrincipal CurrentUser me,
                                           @Valid @RequestBody AnalyzeRiskRequest body) {
        return reports.reanalyze(me, body.reportId(), body.text());
    }

    /**
     * Builds (and executes) the action plan for a risk level, as the original /agent/plan did:
     * FINE/GOOD → ask the user, MODERATE/WARNING → auto-book pending confirmation, otherwise emergency.
     */
    @PostMapping("/agent/plan")
    @Transactional
    public Map<String, Object> plan(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody PlanRequest body) {
        Report report = reports.load(me, body.reportId());
        User user = users.findById(report.getUserId()).orElseThrow(() -> ApiException.notFound("User not found"));
        if (body.userId() != null && !body.userId().isBlank() && !body.userId().equals(user.getPublicId())) {
            throw ApiException.badRequest("report_id does not belong to user_id");
        }

        String risk = body.riskLevel().trim().toUpperCase(Locale.ROOT);
        List<String> plan;
        Map<String, Object> actions = new LinkedHashMap<>();
        switch (risk) {
            case "FINE", "GOOD", "LOW" -> {
                plan = List.of("Ask user for routine appointment");
                actions.put("ambulance", false);
                actions.put("doctor_alert", false);
                actions.put("family_alert", false);
                report.setRequiresConfirmation(true);
                report.setConfirmationStatus("PENDING_USER");
            }
            case "MODERATE", "WARNING", "MEDIUM" -> {
                plan = List.of("Auto-book nearest doctor", "Request user confirmation");
                actions.put("ambulance", false);
                actions.put("doctor_alert", true);
                actions.put("family_alert", false);
                report.setRequiresConfirmation(true);
                report.setConfirmationStatus("PENDING_USER");
                if (appointments.findFirstByReportId(report.getId()).isEmpty()) {
                    appointmentService.scheduleNearest(user.getId(), report.getId(), report.getPatientName(), false,
                            "Auto booked by agent planner", null, null, Duration.ofHours(18));
                }
            }
            default -> {
                plan = List.of("Call ambulance", "Notify nearest hospital", "Alert emergency contact");
                var e = emergencies.trigger(user, report.getId(), "HIGH", null, "Triggered from agent planner");
                actions.put("ambulance", true);
                actions.put("doctor_alert", e.isDoctorAlerted());
                actions.put("family_alert", e.isFamilyAlerted());
                actions.put("eta_minutes", e.getEtaMinutes());
                report.setRequiresConfirmation(false);
                report.setConfirmationStatus("AUTO_EXECUTED");
            }
        }
        report.setAutoActions(Json.write(Map.of("plan", plan, "actions", actions)));
        agentLog.log(report.getId(), "PLANNING", risk, Map.of("plan", plan, "actions", actions));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plan", plan);
        out.put("actions", actions);
        return out;
    }

    @PostMapping("/agent/confirm")
    @Transactional
    public Map<String, Object> confirm(@AuthenticationPrincipal CurrentUser me,
                                       @Valid @RequestBody AgentConfirmRequest body) {
        Map<String, Object> r = reports.confirm(me, body.reportId(), body.actionTaken());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "confirmed");
        out.put("confirmation_status", r.get("confirmation_status"));
        out.put("agent_learning", "updated");
        return out;
    }

    /** Full decision audit trail for a report. */
    @GetMapping("/agent/log/{reportId}")
    public List<Map<String, Object>> log(@AuthenticationPrincipal CurrentUser me, @PathVariable String reportId) {
        Report report = reports.load(me, reportId);
        return agentLog.findByReportIdOrderByCreatedAtAsc(report.getId()).stream().map(l -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("phase", l.getPhase());
            m.put("decision", l.getDecision());
            m.put("details", Json.readAny(l.getDetails()));
            m.put("created_at", l.getCreatedAt());
            return m;
        }).toList();
    }
}

package com.precare.dashboard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.precare.appointments.Appointment;
import com.precare.appointments.AppointmentService;
import com.precare.appointments.Repos.AppointmentRepository;
import com.precare.auth.AuthService;
import com.precare.auth.User;
import com.precare.common.Json;
import com.precare.emergency.Emergency;
import com.precare.emergency.EmergencyRepository;
import com.precare.emergency.EmergencyService;
import com.precare.reports.Report;
import com.precare.reports.ReportRepository;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/dashboard")
@Tag(name = "Dashboard")
public class DashboardController {

    private final ReportRepository reports;
    private final AppointmentRepository appointments;
    private final EmergencyRepository emergencies;
    private final AppointmentService appointmentService;
    private final AuthService auth;

    public DashboardController(ReportRepository reports, AppointmentRepository appointments,
                               EmergencyRepository emergencies, AppointmentService appointmentService, AuthService auth) {
        this.reports = reports;
        this.appointments = appointments;
        this.emergencies = emergencies;
        this.appointmentService = appointmentService;
        this.auth = auth;
    }

    /** Full home-screen payload for the signed-in user. */
    @GetMapping({"", "/"})
    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(@AuthenticationPrincipal CurrentUser me) {
        Long uid = me.id();
        Report last = reports.findFirstByUserIdOrderByCreatedAtDesc(uid).orElse(null);
        Emergency open = emergencies.findFirstByUserIdAndStatusOrderByTriggeredAtDesc(uid, Emergency.OPEN).orElse(null);
        List<Appointment> upcoming =
                appointments.findTop10ByUserIdAndStatusInOrderByAppointmentTimeAsc(uid, Appointment.UPCOMING);

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("total_reports", reports.countByUserId(uid));
        status.put("danger_reports", reports.countByUserIdAndRiskLevel(uid, Report.DANGER));
        status.put("moderate_reports", reports.countByUserIdAndRiskLevel(uid, Report.WARNING));
        status.put("latest_risk_level", last == null ? "N/A" : last.getRiskLevel());
        status.put("system_state", open != null ? "ALERT" : "NORMAL");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("last_uploaded_report", last == null ? null : reportSummary(last));
        out.put("ai_health_status", status);
        out.put("upcoming_appointments", upcoming.stream().map(this::appointment).toList());
        out.put("emergency_status", open == null ? null : EmergencyService.view(open, me.publicId(),
                last != null && last.getId().equals(open.getReportId()) ? last.getPublicId() : null));
        return out;
    }

    /** Compact summary for a given patient (patients: themselves; clinicians: anyone). */
    @GetMapping("/{userId}")
    @Transactional(readOnly = true)
    public Map<String, Object> userDashboard(@AuthenticationPrincipal CurrentUser me, @PathVariable String userId) {
        User user = auth.getByPublicId(userId);
        me.assertCanAccess(user.getId());
        Report last = reports.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElse(null);
        Appointment next = appointments
                .findFirstByUserIdAndStatusInOrderByAppointmentTimeAsc(user.getId(), Appointment.UPCOMING).orElse(null);
        Emergency open = emergencies.findFirstByUserIdAndStatusOrderByTriggeredAtDesc(user.getId(), Emergency.OPEN)
                .orElse(null);

        String health = "Stable";
        if (last != null && Report.DANGER.equals(last.getRiskLevel())) {
            health = "Critical";
        } else if (last != null && Report.WARNING.equals(last.getRiskLevel())) {
            health = "Warning";
        }

        Map<String, Object> lastReport = new LinkedHashMap<>();
        lastReport.put("id", last == null ? null : last.getPublicId());
        lastReport.put("risk", last == null ? "N/A" : last.getRiskLevel());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", user.getPublicId());
        out.put("last_report", lastReport);
        out.put("health_status", health);
        out.put("next_appointment", next == null ? null : appointment(next));
        out.put("emergency_status", open != null && "dispatched".equals(open.getAmbulanceStatus())
                ? "Ambulance on the way" : open != null ? "Emergency open" : "No active emergency");
        return out;
    }

    private Map<String, Object> reportSummary(Report r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getPublicId());
        m.put("report_id", r.getPublicId());
        m.put("patient_name", r.getPatientName());
        m.put("filename", r.getFilename());
        m.put("risk_level", r.getRiskLevel());
        m.put("risk_score", r.getRiskScore());
        m.put("ai_analysis", r.getAiAnalysis());
        m.put("recommendation", r.getRecommendation());
        m.put("auto_actions", Json.readMap(r.getAutoActions()));
        m.put("requires_confirmation", r.isRequiresConfirmation());
        m.put("confirmation_status", r.getConfirmationStatus());
        m.put("created_at", r.getCreatedAt());
        return m;
    }

    private Map<String, Object> appointment(Appointment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getPublicId());
        m.put("appointment_id", a.getPublicId());
        m.put("patient_name", a.getPatientName());
        m.put("doctor_name", a.getDoctorName());
        m.put("doctor", a.getDoctorName());
        m.put("hospital_name", a.getHospitalName());
        m.put("hospital", a.getHospitalName());
        m.put("appointment_time", a.getAppointmentTime());
        m.put("time", appointmentService.formatLocalTime(a.getAppointmentTime()));
        m.put("date", appointmentService.formatLocalDate(a.getAppointmentTime()));
        m.put("status", a.getStatus());
        m.put("notes", a.getNotes());
        return m;
    }
}

package com.precare.emergency;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.precare.auth.Repositories.EmergencyContactRepository;
import com.precare.auth.User;
import com.precare.notify.NotificationService;

/**
 * Emergency escalation. There is no ambulance-dispatch integration yet: {@code ambulance_status}
 * and {@code eta_minutes} are simulated, exactly as in the original backend. Family alerts are real
 * calls to {@link NotificationService} (log-only until an SMS provider is configured).
 */
@Service
public class EmergencyService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmergencyRepository emergencies;
    private final EmergencyContactRepository contacts;
    private final NotificationService notifications;

    public EmergencyService(EmergencyRepository emergencies, EmergencyContactRepository contacts,
                            NotificationService notifications) {
        this.emergencies = emergencies;
        this.contacts = contacts;
        this.notifications = notifications;
    }

    @Transactional
    public Emergency trigger(User user, Long reportId, String severity, String location, String notes) {
        String sev = severity == null || severity.isBlank() ? "HIGH" : severity.trim().toUpperCase(Locale.ROOT);
        boolean ambulance = List.of("CRITICAL", "SEVERE", "HIGH").contains(sev);

        Emergency e = new Emergency();
        e.setUserId(user.getId());
        e.setReportId(reportId);
        e.setSeverity(sev);
        e.setAmbulanceStatus(ambulance ? "dispatched" : "standby");
        e.setEtaMinutes(ambulance ? 5 + RANDOM.nextInt(8) : null);
        e.setLocation(location);
        e.setNotes(notes == null ? "" : notes);
        e.setDoctorAlerted(true);

        List<String> phones = contacts.findByUserIdOrderByPrimaryDescCreatedAtDesc(user.getId()).stream()
                .map(c -> c.getPhoneNumber()).distinct().toList();
        String where = location == null || location.isBlank() ? "" : " Location: " + location + ".";
        notifications.sendSms(phones, "PreCare alert: " + user.getFullName() + " needs urgent maternal care ("
                + sev + ")." + where);
        notifications.pushToUser(user.getId(), "Emergency protocol started",
                "Help is on the way. Stay calm and keep your phone nearby.");
        e.setFamilyAlerted(!phones.isEmpty());
        return emergencies.save(e);
    }

    public static Map<String, Object> view(Emergency e, String userPublicId, String reportPublicId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getPublicId());
        m.put("emergency_id", e.getPublicId());
        m.put("user_id", userPublicId);
        m.put("report_id", reportPublicId);
        m.put("severity", e.getSeverity());
        m.put("ambulance_status", e.getAmbulanceStatus());
        m.put("ambulance", e.getAmbulanceStatus());
        m.put("doctor_alerted", e.isDoctorAlerted());
        m.put("family_alerted", e.isFamilyAlerted());
        m.put("family_notified", e.isFamilyAlerted());
        m.put("eta_minutes", e.getEtaMinutes());
        m.put("location", e.getLocation());
        m.put("status", e.getStatus());
        m.put("notes", e.getNotes());
        m.put("triggered_at", e.getTriggeredAt());
        m.put("resolved_at", e.getResolvedAt());
        return m;
    }

    @Transactional
    public Emergency resolve(Emergency e) {
        if (Emergency.OPEN.equals(e.getStatus())) {
            e.resolve();
        }
        return e;
    }
}

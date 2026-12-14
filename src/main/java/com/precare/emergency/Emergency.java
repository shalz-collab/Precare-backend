package com.precare.emergency;

import java.time.Instant;

import com.precare.common.PublicIds;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "emergencies")
public class Emergency {

    public static final String OPEN = "OPEN";
    public static final String RESOLVED = "RESOLVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true)
    private String publicId = PublicIds.newId(PublicIds.EMERGENCY);

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "report_id")
    private Long reportId;

    @Column(nullable = false)
    private String severity;

    @Column(name = "ambulance_status", nullable = false)
    private String ambulanceStatus;

    @Column(name = "doctor_alerted", nullable = false)
    private boolean doctorAlerted;

    @Column(name = "family_alerted", nullable = false)
    private boolean familyAlerted;

    @Column(name = "eta_minutes")
    private Integer etaMinutes;

    private String location;

    @Column(nullable = false)
    private String status = OPEN;

    @Column(nullable = false)
    private String notes = "";

    @Column(name = "triggered_at", nullable = false)
    private Instant triggeredAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @PrePersist
    void onCreate() {
        triggeredAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getPublicId() { return publicId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getReportId() { return reportId; }
    public void setReportId(Long reportId) { this.reportId = reportId; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getAmbulanceStatus() { return ambulanceStatus; }
    public void setAmbulanceStatus(String v) { this.ambulanceStatus = v; }
    public boolean isDoctorAlerted() { return doctorAlerted; }
    public void setDoctorAlerted(boolean v) { this.doctorAlerted = v; }
    public boolean isFamilyAlerted() { return familyAlerted; }
    public void setFamilyAlerted(boolean v) { this.familyAlerted = v; }
    public Integer getEtaMinutes() { return etaMinutes; }
    public void setEtaMinutes(Integer etaMinutes) { this.etaMinutes = etaMinutes; }
    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }
    public String getStatus() { return status; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getTriggeredAt() { return triggeredAt; }
    public Instant getResolvedAt() { return resolvedAt; }

    public void resolve() {
        this.status = RESOLVED;
        this.resolvedAt = Instant.now();
    }
}

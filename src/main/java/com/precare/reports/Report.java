package com.precare.reports;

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
@Table(name = "reports")
public class Report {

    /** Stored risk levels (what clients see): GOOD, WARNING or DANGER. */
    public static final String GOOD = "GOOD";
    public static final String WARNING = "WARNING";
    public static final String DANGER = "DANGER";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true)
    private String publicId = PublicIds.newId(PublicIds.REPORT);

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "patient_name", nullable = false)
    private String patientName;

    private Integer age;

    @Column(nullable = false)
    private String filename;

    @Column(name = "content_type")
    private String contentType;

    @Column(name = "storage_key", nullable = false)
    private String storageKey;

    @Column(name = "extracted_text", nullable = false)
    private String extractedText = "";

    @Column(name = "structured_data", nullable = false)
    private String structuredData = "{}";

    @Column(nullable = false)
    private String indicators = "[]";

    @Column(name = "key_signals", nullable = false)
    private String keySignals = "[]";

    @Column(name = "risk_level", nullable = false)
    private String riskLevel = "UNKNOWN";

    @Column(name = "risk_score", nullable = false)
    private double riskScore;

    @Column(name = "ai_analysis", nullable = false)
    private String aiAnalysis = "";

    @Column(nullable = false)
    private String recommendation = "";

    @Column(name = "auto_actions", nullable = false)
    private String autoActions = "{}";

    @Column(name = "requires_confirmation", nullable = false)
    private boolean requiresConfirmation;

    @Column(name = "confirmation_status", nullable = false)
    private String confirmationStatus = "NOT_REQUIRED";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getPublicId() { return publicId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getPatientName() { return patientName; }
    public void setPatientName(String patientName) { this.patientName = patientName; }
    public Integer getAge() { return age; }
    public void setAge(Integer age) { this.age = age; }
    public String getFilename() { return filename; }
    public void setFilename(String filename) { this.filename = filename; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getStorageKey() { return storageKey; }
    public void setStorageKey(String storageKey) { this.storageKey = storageKey; }
    public String getExtractedText() { return extractedText; }
    public void setExtractedText(String extractedText) { this.extractedText = extractedText; }
    public String getStructuredData() { return structuredData; }
    public void setStructuredData(String structuredData) { this.structuredData = structuredData; }
    public String getIndicators() { return indicators; }
    public void setIndicators(String indicators) { this.indicators = indicators; }
    public String getKeySignals() { return keySignals; }
    public void setKeySignals(String keySignals) { this.keySignals = keySignals; }
    public String getRiskLevel() { return riskLevel; }
    public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }
    public double getRiskScore() { return riskScore; }
    public void setRiskScore(double riskScore) { this.riskScore = riskScore; }
    public String getAiAnalysis() { return aiAnalysis; }
    public void setAiAnalysis(String aiAnalysis) { this.aiAnalysis = aiAnalysis; }
    public String getRecommendation() { return recommendation; }
    public void setRecommendation(String recommendation) { this.recommendation = recommendation; }
    public String getAutoActions() { return autoActions; }
    public void setAutoActions(String autoActions) { this.autoActions = autoActions; }
    public boolean isRequiresConfirmation() { return requiresConfirmation; }
    public void setRequiresConfirmation(boolean v) { this.requiresConfirmation = v; }
    public String getConfirmationStatus() { return confirmationStatus; }
    public void setConfirmationStatus(String v) { this.confirmationStatus = v; }
    public Instant getCreatedAt() { return createdAt; }
}

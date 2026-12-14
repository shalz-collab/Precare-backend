package com.precare.twin;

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
@Table(name = "digital_twins")
public class DigitalTwin {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true)
    private String publicId = PublicIds.newId(PublicIds.TWIN);

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "model_state", nullable = false)
    private String modelState;

    @Column(name = "risk_prediction", nullable = false)
    private String riskPrediction;

    @Column(name = "future_alert", nullable = false)
    private String futureAlert;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected DigitalTwin() {
    }

    public DigitalTwin(Long userId, String modelState, String riskPrediction, String futureAlert) {
        this.userId = userId;
        this.modelState = modelState;
        this.riskPrediction = riskPrediction;
        this.futureAlert = futureAlert;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public String getPublicId() { return publicId; }
    public Long getUserId() { return userId; }
    public String getModelState() { return modelState; }
    public String getRiskPrediction() { return riskPrediction; }
    public String getFutureAlert() { return futureAlert; }
    public Instant getCreatedAt() { return createdAt; }
}

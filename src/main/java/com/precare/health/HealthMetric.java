package com.precare.health;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "health_metrics")
public class HealthMetric {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private double hemoglobin;

    @Column(name = "systolic_bp", nullable = false)
    private int systolicBp;

    @Column(name = "diastolic_bp", nullable = false)
    private int diastolicBp;

    @Column(name = "blood_glucose", nullable = false)
    private double bloodGlucose;

    @Column(name = "weight_kg", nullable = false)
    private double weightKg;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected HealthMetric() {
    }

    public HealthMetric(Long userId, double hemoglobin, int systolicBp, int diastolicBp, double bloodGlucose,
                        double weightKg) {
        this.userId = userId;
        this.hemoglobin = hemoglobin;
        this.systolicBp = systolicBp;
        this.diastolicBp = diastolicBp;
        this.bloodGlucose = bloodGlucose;
        this.weightKg = weightKg;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public double getHemoglobin() { return hemoglobin; }
    public int getSystolicBp() { return systolicBp; }
    public int getDiastolicBp() { return diastolicBp; }
    public double getBloodGlucose() { return bloodGlucose; }
    public double getWeightKg() { return weightKg; }
    public Instant getCreatedAt() { return createdAt; }
}

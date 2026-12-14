package com.precare.agent;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Audit trail of every automated decision (perception, reasoning, planning, acting, feedback). */
@Entity
@Table(name = "agent_actions")
public class AgentActionLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "report_id")
    private Long reportId;

    @Column(nullable = false)
    private String phase;

    @Column(nullable = false)
    private String decision;

    @Column(nullable = false)
    private String details;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AgentActionLog() {
    }

    public AgentActionLog(Long reportId, String phase, String decision, String details) {
        this.reportId = reportId;
        this.phase = phase;
        this.decision = decision;
        this.details = details;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getReportId() { return reportId; }
    public String getPhase() { return phase; }
    public String getDecision() { return decision; }
    public String getDetails() { return details; }
    public Instant getCreatedAt() { return createdAt; }
}

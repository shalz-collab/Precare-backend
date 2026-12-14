package com.precare.auth;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "password_reset_tokens")
public class PasswordResetToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "token_hash", nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean used;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PasswordResetToken() {
    }

    public PasswordResetToken(Long userId, String tokenHash, Instant expiresAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public Long getUserId() { return userId; }
    public String getTokenHash() { return tokenHash; }
    public boolean isUsable(Instant now) { return !used && expiresAt.isAfter(now) && attempts < MAX_ATTEMPTS; }
    public void markUsed() { this.used = true; }

    /** Wrong guesses allowed before the code stops working (a 6-digit code has 1,000,000 values). */
    public static final int MAX_ATTEMPTS = 5;

    public void recordFailedAttempt() {
        attempts++;
        if (attempts >= MAX_ATTEMPTS) {
            used = true;
        }
    }
}

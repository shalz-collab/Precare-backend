package com.precare.devices;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** A client installation (iOS, Android or web) that can receive push notifications. */
@Entity
@Table(name = "devices")
public class Device {

    public enum Platform { IOS, ANDROID, WEB }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    private Platform platform;

    @Column(name = "push_token", nullable = false, unique = true)
    private String pushToken;

    @Column(name = "app_version")
    private String appVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    protected Device() {
    }

    public Device(Long userId, Platform platform, String pushToken, String appVersion) {
        this.userId = userId;
        this.platform = platform;
        this.pushToken = pushToken;
        this.appVersion = appVersion;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        lastSeenAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Platform getPlatform() { return platform; }
    public String getPushToken() { return pushToken; }
    public String getAppVersion() { return appVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }

    public void refresh(Long userId, Platform platform, String appVersion) {
        this.userId = userId;
        this.platform = platform;
        this.appVersion = appVersion;
        this.lastSeenAt = Instant.now();
    }
}

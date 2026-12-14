package com.precare.appointments;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Read-only directory entry (seeded by Flyway, maintained by ops). */
@Entity
@Table(name = "hospitals")
public class Hospital {

    @Id
    private Long id;

    @Column(nullable = false, unique = true)
    private String code;

    @Column(nullable = false)
    private String name;

    @Column(name = "doctor_name", nullable = false)
    private String doctorName;

    private String specialization;
    private Double rating;

    @Column(name = "user_ratings_total")
    private Integer userRatingsTotal;

    private String address;

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    private String phone;
    private String website;

    @Column(name = "ai_recommended", nullable = false)
    private boolean aiRecommended;

    private String availability;
    private String experience;

    @Column(nullable = false)
    private boolean active;

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getDoctorName() { return doctorName; }
    public String getSpecialization() { return specialization; }
    public Double getRating() { return rating; }
    public Integer getUserRatingsTotal() { return userRatingsTotal; }
    public String getAddress() { return address; }
    public double getLatitude() { return latitude; }
    public double getLongitude() { return longitude; }
    public String getPhone() { return phone; }
    public String getWebsite() { return website; }
    public boolean isAiRecommended() { return aiRecommended; }
    public String getAvailability() { return availability; }
    public String getExperience() { return experience; }
    public boolean isActive() { return active; }
}

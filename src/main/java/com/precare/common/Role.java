package com.precare.common;

import java.util.Locale;
import java.util.Set;

public enum Role {
    PATIENT, DOCTOR, EMERGENCY, HEALTHCARE_STAFF, ADMIN;

    /** Roles that may read other patients' records. */
    public static final Set<Role> CLINICAL = Set.of(DOCTOR, EMERGENCY, HEALTHCARE_STAFF, ADMIN);

    /** Accepts the canonical names plus the aliases the mobile apps send ("staff", "responder"). */
    public static Role parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return PATIENT;
        }
        String v = raw.trim().toUpperCase(Locale.ROOT);
        return switch (v) {
            case "STAFF", "HEALTHCARE_STAFF" -> HEALTHCARE_STAFF;
            case "RESPONDER", "EMERGENCY_RESPONDER", "EMERGENCY" -> EMERGENCY;
            case "DOCTOR" -> DOCTOR;
            case "ADMIN" -> ADMIN;
            case "PATIENT" -> PATIENT;
            default -> throw ApiException.badRequest("Invalid role");
        };
    }

    public boolean isClinical() {
        return CLINICAL.contains(this);
    }
}

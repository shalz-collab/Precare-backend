package com.precare.auth;

import java.time.Instant;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request/response bodies for /auth. JSON field names are snake_case (global naming strategy),
 * e.g. {@code refreshToken} is sent as {@code refresh_token}.
 */
public final class AuthDtos {

    private AuthDtos() {
    }

    /** Body of POST /auth/signup (the shape the mobile apps send). */
    public record SignupRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Size(max = 200) String name,
            String role,
            @Size(max = 40) String phone,
            @Size(max = 40) String emergencyContact) {
    }

    /** Body of POST /auth/register (older client shape, kept for compatibility). */
    public record RegisterRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Size(min = 8, max = 128) String password,
            String role,
            @Size(max = 40) String mobile,
            @Size(max = 200) String emergencyContactName,
            @Size(max = 40) String emergencyContactPhone) {
    }

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record LogoutRequest(String refreshToken) {
    }

    public record ForgotPasswordRequest(@NotBlank @Email String email) {
    }

    /** {@code token} is the 6-digit code from the reset e-mail; it is only valid together with the e-mail. */
    public record ResetPasswordRequest(@NotBlank @Email String email, @NotBlank String token,
                                       @NotBlank @Size(min = 8, max = 128) String newPassword) {
    }

    public record ChangePasswordRequest(@NotBlank String currentPassword,
                                        @NotBlank @Size(min = 8, max = 128) String newPassword) {
    }

    /**
     * "Sign in with Google". Native apps send the Google ID token ({@code id_token}) they got from
     * Credential Manager (Android) or Google Sign-In (iOS). The older Supabase flow sends a Supabase
     * session ({@code access_token}) instead.
     */
    public record GoogleSignInRequest(@Size(max = 8192) String idToken, @Size(max = 8192) String accessToken,
                                      String refreshToken, Long expiresAt) {
    }

    public record UpdateProfileRequest(
            @Size(max = 200) String fullName,
            @Size(max = 40) String mobile,
            @Size(max = 200) String emergencyContactName,
            @Size(max = 40) String emergencyContactPhone) {
    }

    public record EmergencyContactRequest(
            @Size(max = 100) String label,
            @NotBlank @Size(max = 40) String phoneNumber,
            @Size(max = 100) String relationship,
            Boolean isPrimary) {
    }

    public record EmergencyContactView(Long id, String userId, String label, String phoneNumber,
                                       String relationship, boolean isPrimary, Instant createdAt) {
        static EmergencyContactView of(EmergencyContact c, String userPublicId) {
            return new EmergencyContactView(c.getId(), userPublicId, c.getLabel(), c.getPhoneNumber(),
                    c.getRelationship(), c.isPrimary(), c.getCreatedAt());
        }
    }

    /** Public view of a user. {@code name} duplicates {@code full_name} for older clients. */
    public record UserView(String id, String email, String name, String fullName, String role, String mobile,
                           String emergencyContactName, String emergencyContactPhone, boolean isActive,
                           Instant createdAt) {
        public static UserView of(User u) {
            return new UserView(u.getPublicId(), u.getEmail(), u.getFullName(), u.getFullName(), u.getRole().name(),
                    u.getMobile(), u.getEmergencyContactName(), u.getEmergencyContactPhone(), u.isActive(),
                    u.getCreatedAt());
        }
    }

    /**
     * Returned by signup, login, refresh and Google sign-in. {@code token} mirrors
     * {@code access_token} because the original API used that name.
     */
    public record AuthResponse(String status, String accessToken, String token, String tokenType, long expiresIn,
                               Instant expiresAt, String refreshToken, String userId, UserView user) {
    }

    public record MessageResponse(String status, String message) {
    }
}

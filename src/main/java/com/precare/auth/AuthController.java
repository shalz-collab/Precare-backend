package com.precare.auth;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.precare.auth.AuthDtos.AuthResponse;
import com.precare.common.ApiException;
import com.precare.auth.AuthDtos.EmergencyContactRequest;
import com.precare.auth.AuthDtos.EmergencyContactView;
import com.precare.auth.AuthDtos.MessageResponse;
import com.precare.auth.AuthDtos.UserView;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/auth")
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an account and sign in")
    public AuthResponse signup(@Valid @RequestBody AuthDtos.SignupRequest body) {
        User user = auth.register(new AuthService.NewUser(body.email(), body.name(), body.password(), body.role(),
                body.phone(), null, body.emergencyContact()));
        return auth.issueSession(user);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an account without signing in (older client shape)")
    public UserView register(@Valid @RequestBody AuthDtos.RegisterRequest body) {
        User user = auth.register(new AuthService.NewUser(body.email(), body.fullName(), body.password(), body.role(),
                body.mobile(), body.emergencyContactName(), body.emergencyContactPhone()));
        return UserView.of(user);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody AuthDtos.LoginRequest body) {
        return auth.issueSession(auth.authenticate(body.email(), body.password()));
    }

    /** Older login response shape: {@code access_token, token_type, expires_at, user}. */
    @PostMapping("/login/legacy")
    public Map<String, Object> loginLegacy(@Valid @RequestBody AuthDtos.LoginRequest body) {
        AuthResponse r = auth.issueSession(auth.authenticate(body.email(), body.password()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access_token", r.accessToken());
        out.put("refresh_token", r.refreshToken());
        out.put("token_type", r.tokenType());
        out.put("expires_at", r.expiresAt());
        out.put("user", r.user());
        return out;
    }

    @PostMapping("/refresh")
    @Operation(summary = "Exchange a refresh token for a new access + refresh token pair")
    public AuthResponse refresh(@Valid @RequestBody AuthDtos.RefreshRequest body) {
        return auth.refresh(body.refreshToken());
    }

    @PostMapping("/google")
    @Operation(summary = "Sign in with Google: a Google ID token (native apps) or a Supabase OAuth session")
    public AuthResponse google(@Valid @RequestBody AuthDtos.GoogleSignInRequest body) {
        User user;
        if (body.idToken() != null && !body.idToken().isBlank()) {
            user = auth.signInWithGoogle(body.idToken());
        } else if (body.accessToken() != null && !body.accessToken().isBlank()) {
            user = auth.signInWithSupabase(body.accessToken());
        } else {
            throw ApiException.badRequest("id_token is required");
        }
        return auth.issueSession(user);
    }

    @PostMapping("/forgot-password")
    public MessageResponse forgotPassword(@Valid @RequestBody AuthDtos.ForgotPasswordRequest body) {
        auth.requestPasswordReset(body.email());
        return new MessageResponse("success",
                "If an account exists for this email, password reset instructions have been sent.");
    }

    @PostMapping("/reset-password")
    public MessageResponse resetPassword(@Valid @RequestBody AuthDtos.ResetPasswordRequest body) {
        auth.resetPassword(body.email(), body.token(), body.newPassword());
        return new MessageResponse("success", "Password updated. Please sign in again.");
    }

    @PostMapping("/change-password")
    public MessageResponse changePassword(@AuthenticationPrincipal CurrentUser me,
                                          @Valid @RequestBody AuthDtos.ChangePasswordRequest body) {
        auth.changePassword(me.id(), body.currentPassword(), body.newPassword());
        return new MessageResponse("success", "Password updated. Other sessions were signed out.");
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal CurrentUser me) {
        return UserView.of(auth.getUser(me.id()));
    }

    @PatchMapping("/me")
    public UserView updateMe(@AuthenticationPrincipal CurrentUser me,
                             @Valid @RequestBody AuthDtos.UpdateProfileRequest body) {
        return UserView.of(auth.updateProfile(me.id(), body));
    }

    @PostMapping("/logout")
    public Map<String, String> logout(@AuthenticationPrincipal CurrentUser me,
                                      @RequestBody(required = false) AuthDtos.LogoutRequest body) {
        auth.logout(me.id(), body == null ? null : body.refreshToken());
        return Map.of("status", "logged_out");
    }

    @PostMapping("/emergency-contacts")
    @ResponseStatus(HttpStatus.CREATED)
    public EmergencyContactView addContact(@AuthenticationPrincipal CurrentUser me,
                                           @Valid @RequestBody EmergencyContactRequest body) {
        return auth.addEmergencyContact(me.id(), me.publicId(), body);
    }

    @GetMapping("/emergency-contacts")
    public List<EmergencyContactView> contacts(@AuthenticationPrincipal CurrentUser me) {
        return auth.listEmergencyContacts(me.id(), me.publicId());
    }

    @DeleteMapping("/emergency-contacts/{contactId}")
    public Map<String, String> deleteContact(@AuthenticationPrincipal CurrentUser me, @PathVariable Long contactId) {
        auth.deleteEmergencyContact(me.id(), contactId);
        return Map.of("status", "deleted");
    }
}

package com.precare.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.precare.auth.AuthDtos.AuthResponse;
import com.precare.auth.AuthDtos.EmergencyContactView;
import com.precare.auth.AuthDtos.UserView;
import com.precare.auth.Repositories.EmergencyContactRepository;
import com.precare.auth.Repositories.PasswordResetTokenRepository;
import com.precare.auth.Repositories.RefreshTokenRepository;
import com.precare.auth.Repositories.UserRepository;
import com.precare.common.ApiException;
import com.precare.common.PublicIds;
import com.precare.common.Role;
import com.precare.config.PreCareProperties;
import com.precare.notify.NotificationService;
import com.precare.security.JwtService;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordResetTokenRepository resetTokens;
    private final EmergencyContactRepository contacts;
    private final PasswordHasher hasher;
    private final JwtService jwt;
    private final SupabaseIdentityClient supabase;
    private final GoogleIdTokenVerifier google;
    private final NotificationService notifications;
    private final PreCareProperties props;
    private final Set<Role> selfRegistrationRoles;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens,
                       PasswordResetTokenRepository resetTokens, EmergencyContactRepository contacts,
                       PasswordHasher hasher, JwtService jwt, SupabaseIdentityClient supabase,
                       GoogleIdTokenVerifier google, NotificationService notifications, PreCareProperties props) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.resetTokens = resetTokens;
        this.contacts = contacts;
        this.hasher = hasher;
        this.jwt = jwt;
        this.supabase = supabase;
        this.google = google;
        this.notifications = notifications;
        this.props = props;
        List<String> allowed = props.auth().selfRegistrationRoles() == null
                ? List.of("PATIENT") : props.auth().selfRegistrationRoles();
        this.selfRegistrationRoles = allowed.stream().map(Role::parse)
                .filter(r -> r != Role.ADMIN) // never self-assignable
                .collect(Collectors.toUnmodifiableSet());
    }

    public record NewUser(String email, String fullName, String password, String role, String mobile,
                          String emergencyContactName, String emergencyContactPhone) {
    }

    // ---------------------------------------------------------------- registration & login

    @Transactional
    public User register(NewUser in) {
        String email = normalizeEmail(in.email());
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("Email already registered");
        }
        Role role = Role.parse(in.role());
        if (!selfRegistrationRoles.contains(role)) {
            throw ApiException.forbidden("Role " + role + " cannot be self-assigned");
        }

        User user = new User();
        user.setEmail(email);
        user.setFullName(in.fullName().trim());
        user.setPasswordHash(hasher.hash(in.password()));
        user.setRole(role);
        user.setMobile(blankToNull(in.mobile()));
        user.setEmergencyContactName(blankToNull(in.emergencyContactName()));
        user.setEmergencyContactPhone(blankToNull(in.emergencyContactPhone()));
        users.save(user);

        if (user.getEmergencyContactPhone() != null) {
            contacts.save(new EmergencyContact(user.getId(), "Primary Contact", user.getEmergencyContactPhone(),
                    user.getEmergencyContactName(), true));
        }
        return user;
    }

    @Transactional
    public User authenticate(String rawEmail, String password) {
        User user = users.findByEmail(normalizeEmail(rawEmail))
                .orElseThrow(() -> ApiException.unauthorized("Invalid credentials"));
        if (!hasher.matches(password, user.getPasswordHash())) {
            throw ApiException.unauthorized("Invalid credentials");
        }
        if (!user.isActive()) {
            throw ApiException.forbidden("User is inactive");
        }
        if (hasher.isLegacy(user.getPasswordHash())) {
            user.setPasswordHash(hasher.hash(password)); // transparent upgrade of migrated accounts
        }
        return user;
    }

    /** Access token + new refresh token for a freshly authenticated user. */
    @Transactional
    public AuthResponse issueSession(User user) {
        var access = jwt.issueAccessToken(user);
        String rawRefresh = PublicIds.randomToken(48);
        refreshTokens.save(new RefreshToken(user.getId(), PasswordHasher.sha256Hex(rawRefresh),
                Instant.now().plus(props.jwt().refreshTokenTtl())));
        return new AuthResponse("success", access.token(), access.token(), "bearer", jwt.accessTokenTtlSeconds(),
                access.expiresAt(), rawRefresh, user.getPublicId(), UserView.of(user));
    }

    /**
     * Rotates the refresh token: the presented one is revoked and a new pair is issued.
     * The 401 for a replayed token must not roll back the family-wide revocation, hence noRollbackFor.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse refresh(String rawRefresh) {
        RefreshToken stored = refreshTokens.findByTokenHash(PasswordHasher.sha256Hex(rawRefresh))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (stored.isRevoked()) {
            // A revoked token being replayed means it may have leaked: end every session of that user.
            refreshTokens.revokeAllForUser(stored.getUserId());
            throw ApiException.unauthorized("Refresh token reuse detected; please sign in again");
        }
        if (!stored.isUsable(Instant.now())) {
            throw ApiException.unauthorized("Refresh token expired");
        }
        User user = users.findById(stored.getUserId())
                .filter(User::isActive)
                .orElseThrow(() -> ApiException.unauthorized("Invalid token user"));
        stored.revoke();
        return issueSession(user);
    }

    @Transactional
    public void logout(Long userId, String rawRefresh) {
        if (rawRefresh != null && !rawRefresh.isBlank()) {
            refreshTokens.findByTokenHash(PasswordHasher.sha256Hex(rawRefresh))
                    .filter(t -> t.getUserId().equals(userId))
                    .ifPresent(RefreshToken::revoke);
        } else {
            refreshTokens.revokeAllForUser(userId);
        }
    }

    @Transactional
    public User signInWithSupabase(String accessToken) {
        SupabaseIdentityClient.Identity identity = supabase.verify(accessToken);
        return signInExternal(identity.email(), identity.fullName(), "SUPABASE");
    }

    /**
     * Signs in with a verified Google ID token. A new e-mail creates a patient account; an existing
     * account with the same (Google-verified) e-mail is signed in, so people who registered with a
     * password can also use Google.
     */
    @Transactional
    public User signInWithGoogle(String idToken) {
        GoogleIdTokenVerifier.Identity identity = google.verify(idToken);
        return signInExternal(identity.email(), identity.fullName(), "GOOGLE");
    }

    private User signInExternal(String rawEmail, String fullName, String provider) {
        String email = normalizeEmail(rawEmail);
        return users.findByEmail(email).map(existing -> {
            if (!existing.isActive()) {
                throw ApiException.forbidden("User is inactive");
            }
            return existing;
        }).orElseGet(() -> {
            User u = new User();
            u.setEmail(email);
            u.setFullName(fullName);
            // No usable password: the account signs in through the identity provider only
            // (until the user sets one with "Forgot password").
            u.setPasswordHash(hasher.hash(PublicIds.randomToken(32)));
            u.setAuthProvider(provider);
            u.setRole(Role.PATIENT);
            return users.save(u);
        });
    }

    // ---------------------------------------------------------------- password management

    /** Always succeeds from the caller's point of view, so e-mail addresses cannot be probed. */
    @Transactional
    public void requestPasswordReset(String rawEmail) {
        users.findByEmail(normalizeEmail(rawEmail)).filter(User::isActive).ifPresent(user -> {
            // Only the newest code works: requesting another one cancels the earlier ones.
            resetTokens.findByUserIdAndUsedFalse(user.getId()).forEach(PasswordResetToken::markUsed);
            String code = String.format(Locale.ROOT, "%06d", RESET_CODES.nextInt(1_000_000));
            Duration ttl = props.auth().passwordResetTtl();
            resetTokens.save(new PasswordResetToken(user.getId(), resetCodeHash(user.getId(), code),
                    Instant.now().plus(ttl)));
            notifications.sendEmail(user.getEmail(), "Reset your PreCare password",
                    "Your PreCare password reset code is " + code + ". It expires in " + ttl.toMinutes()
                            + " minutes. If you didn't ask to reset your password, you can ignore this e-mail.");
        });
    }

    /**
     * Checks the 6-digit code for this e-mail. Wrong guesses are counted (and kept even though the
     * request fails) so the code dies after {@link PasswordResetToken#MAX_ATTEMPTS} tries.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void resetPassword(String rawEmail, String rawCode, String newPassword) {
        ApiException invalid = ApiException.badRequest("Invalid or expired reset code");
        User user = users.findByEmail(normalizeEmail(rawEmail)).filter(User::isActive).orElseThrow(() -> invalid);
        PasswordResetToken token = resetTokens.findFirstByUserIdAndUsedFalseOrderByCreatedAtDesc(user.getId())
                .filter(t -> t.isUsable(Instant.now()))
                .orElseThrow(() -> invalid);
        String code = rawCode == null ? "" : rawCode.replaceAll("\\s", "");
        if (!MessageDigest.isEqual(resetCodeHash(user.getId(), code).getBytes(StandardCharsets.US_ASCII),
                token.getTokenHash().getBytes(StandardCharsets.US_ASCII))) {
            token.recordFailedAttempt();
            throw invalid;
        }
        user.setPasswordHash(hasher.hash(newPassword));
        token.markUsed();
        refreshTokens.revokeAllForUser(user.getId());
    }

    private static final SecureRandom RESET_CODES = new SecureRandom();

    /** Salted with the user id, so equal codes of different users never share a hash. */
    private static String resetCodeHash(Long userId, String code) {
        return PasswordHasher.sha256Hex("reset:" + userId + ":" + code);
    }

    @Transactional
    public void changePassword(Long userId, String current, String newPassword) {
        User user = getUser(userId);
        if (!hasher.matches(current, user.getPasswordHash())) {
            throw ApiException.badRequest("Current password is incorrect");
        }
        user.setPasswordHash(hasher.hash(newPassword));
        refreshTokens.revokeAllForUser(userId);
    }

    // ---------------------------------------------------------------- profile & contacts

    @Transactional(readOnly = true)
    public User getUser(Long id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    @Transactional(readOnly = true)
    public User getByPublicId(String publicId) {
        return users.findByPublicId(publicId).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    @Transactional
    public User updateProfile(Long userId, AuthDtos.UpdateProfileRequest req) {
        User u = getUser(userId);
        if (req.fullName() != null && !req.fullName().isBlank()) {
            u.setFullName(req.fullName().trim());
        }
        if (req.mobile() != null) {
            u.setMobile(blankToNull(req.mobile()));
        }
        if (req.emergencyContactName() != null) {
            u.setEmergencyContactName(blankToNull(req.emergencyContactName()));
        }
        if (req.emergencyContactPhone() != null) {
            u.setEmergencyContactPhone(blankToNull(req.emergencyContactPhone()));
        }
        return u;
    }

    @Transactional
    public EmergencyContactView addEmergencyContact(Long userId, String userPublicId,
                                                    AuthDtos.EmergencyContactRequest req) {
        boolean primary = Boolean.TRUE.equals(req.isPrimary());
        if (primary) {
            contacts.clearPrimary(userId);
        }
        String label = req.label() == null || req.label().isBlank() ? "Emergency" : req.label().trim();
        EmergencyContact c = contacts.save(
                new EmergencyContact(userId, label, req.phoneNumber().trim(), blankToNull(req.relationship()), primary));
        return EmergencyContactView.of(c, userPublicId);
    }

    @Transactional(readOnly = true)
    public List<EmergencyContactView> listEmergencyContacts(Long userId, String userPublicId) {
        return contacts.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .map(c -> EmergencyContactView.of(c, userPublicId)).toList();
    }

    @Transactional
    public void deleteEmergencyContact(Long userId, Long contactId) {
        EmergencyContact c = contacts.findById(contactId)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Contact not found"));
        contacts.delete(c);
    }

    @Scheduled(cron = "0 17 3 * * *")
    @Transactional
    public void purgeExpiredRefreshTokens() {
        int n = refreshTokens.deleteExpired(Instant.now());
        if (n > 0) {
            log.info("Purged {} expired refresh tokens", n);
        }
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

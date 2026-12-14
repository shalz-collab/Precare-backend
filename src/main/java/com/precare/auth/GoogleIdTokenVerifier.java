package com.precare.auth;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import com.precare.common.ApiException;
import com.precare.config.PreCareProperties;

/**
 * Verifies a Google ID token from "Sign in with Google" (Android Credential Manager, iOS Google
 * Sign-In, or the web). The token is a JWT signed by Google: its signature is checked against
 * Google's published keys, and its issuer, audience (one of our OAuth client IDs) and expiry are
 * checked before the e-mail address in it is trusted. Disabled unless GOOGLE_CLIENT_IDS is set.
 */
@Component
public class GoogleIdTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleIdTokenVerifier.class);
    private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    public record Identity(String subject, String email, String fullName) {
    }

    private final JwtDecoder decoder;

    @Autowired
    public GoogleIdTokenVerifier(PreCareProperties props) {
        this(createDecoder(props.auth() == null ? null : props.auth().google()));
    }

    /** For tests: a decoder that already checks signatures and claims. */
    GoogleIdTokenVerifier(JwtDecoder decoder) {
        this.decoder = decoder;
    }

    private static JwtDecoder createDecoder(PreCareProperties.Google cfg) {
        if (cfg == null || !cfg.configured()) {
            return null;
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(cfg.jwksUri())
                .restOperations(new RestTemplate(factory))
                .build();
        decoder.setJwtValidator(validator(cfg.acceptedClientIds()));
        log.info("[auth] Sign in with Google enabled for {} client ID(s)", cfg.acceptedClientIds().size());
        return decoder;
    }

    /** Expiry/not-before (with clock skew), Google as issuer, and one of our client IDs as audience. */
    static OAuth2TokenValidator<Jwt> validator(List<String> clientIds) {
        OAuth2TokenValidator<Jwt> issuer = jwt -> ISSUERS.contains(jwt.getClaimAsString("iss"))
                ? OAuth2TokenValidatorResult.success()
                : failure("The token was not issued by Google");
        OAuth2TokenValidator<Jwt> audience = jwt -> jwt.getAudience() != null
                && jwt.getAudience().stream().anyMatch(clientIds::contains)
                ? OAuth2TokenValidatorResult.success()
                : failure("The token is for a different app");
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(), issuer, audience);
    }

    private static OAuth2TokenValidatorResult failure(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", description, null));
    }

    public Identity verify(String idToken) {
        if (decoder == null) {
            throw new ApiException(HttpStatus.NOT_IMPLEMENTED,
                    "Sign in with Google is not configured on this server (set GOOGLE_CLIENT_IDS).");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken);
        } catch (BadJwtException e) {
            log.info("[auth] Google ID token rejected: {}", e.getMessage());
            throw ApiException.unauthorized("Google sign-in failed. Please try again.");
        } catch (JwtException e) {
            // Google's keys could not be fetched: not the user's fault.
            log.warn("[auth] Google ID token could not be verified: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Google sign-in is temporarily unavailable. Please try again.");
        }
        String email = jwt.getClaimAsString("email");
        if (email == null || email.isBlank()) {
            throw ApiException.unauthorized("Your Google account has no e-mail address");
        }
        if (!Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"))) {
            throw ApiException.unauthorized("Your Google e-mail address is not verified");
        }
        String name = jwt.getClaimAsString("name");
        if (name == null || name.isBlank()) {
            int at = email.indexOf('@');
            name = at > 0 ? email.substring(0, at) : email;
        }
        return new Identity(jwt.getSubject(), email, name);
    }
}

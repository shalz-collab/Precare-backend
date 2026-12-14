package com.precare.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.precare.common.ApiException;
import com.precare.config.PreCareProperties;

class GoogleIdTokenVerifierTest {

    private static final String CLIENT_ID = "1234-web.apps.googleusercontent.com";
    private static final KeyPair GOOGLE_KEY = rsa();
    private static final KeyPair OTHER_KEY = rsa();

    private final GoogleIdTokenVerifier verifier = verifierTrusting(GOOGLE_KEY);

    @Test
    void acceptsValidGoogleToken() {
        var identity = verifier.verify(token(GOOGLE_KEY, c -> { }));
        assertThat(identity.email()).isEqualTo("mother@gmail.com");
        assertThat(identity.fullName()).isEqualTo("Asha Mother");
        assertThat(identity.subject()).isEqualTo("1099");
        // Google sometimes omits the https:// in the issuer.
        assertThat(verifier.verify(token(GOOGLE_KEY, c -> c.issuer("accounts.google.com"))).email())
                .isEqualTo("mother@gmail.com");
    }

    @Test
    void fallsBackToEmailNameWhenTokenHasNoName() {
        assertThat(verifier.verify(token(GOOGLE_KEY, c -> c.claim("name", null))).fullName()).isEqualTo("mother");
    }

    @Test
    void rejectsForgedExpiredOrForeignTokens() {
        assertUnauthorized(token(OTHER_KEY, c -> { }));                                    // not signed by Google
        assertUnauthorized(token(GOOGLE_KEY, c -> c.audience("someone-elses-app")));       // other app's token
        assertUnauthorized(token(GOOGLE_KEY, c -> c.issuer("https://evil.example.com")));  // not Google
        assertUnauthorized(token(GOOGLE_KEY, c -> c.expirationTime(Date.from(Instant.now().minusSeconds(600)))));
        assertUnauthorized(token(GOOGLE_KEY, c -> c.claim("email_verified", false)));
        assertUnauthorized(token(GOOGLE_KEY, c -> c.claim("email", null)));
        assertUnauthorized("not-a-jwt");
    }

    @Test
    void notConfiguredWithoutClientIds() {
        var auth = new PreCareProperties.Auth(List.of("PATIENT"), null, null,
                new PreCareProperties.Google(List.of(" "), "https://www.googleapis.com/oauth2/v3/certs"));
        var unconfigured = new GoogleIdTokenVerifier(new PreCareProperties(null, auth, null, null, null, null, "UTC"));
        assertThatThrownBy(() -> unconfigured.verify(token(GOOGLE_KEY, c -> { })))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_IMPLEMENTED));
    }

    private void assertUnauthorized(String idToken) {
        assertThatThrownBy(() -> verifier.verify(idToken))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    private static GoogleIdTokenVerifier verifierTrusting(KeyPair key) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) key.getPublic()).build();
        decoder.setJwtValidator(GoogleIdTokenVerifier.validator(List.of(CLIENT_ID, "1234-ios.apps.googleusercontent.com")));
        return new GoogleIdTokenVerifier(decoder);
    }

    private static String token(KeyPair key, Consumer<JWTClaimsSet.Builder> customize) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(CLIENT_ID)
                .subject("1099")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)))
                .claim("email", "mother@gmail.com")
                .claim("email_verified", true)
                .claim("name", "Asha Mother");
        customize.accept(claims);
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
            jwt.sign(new RSASSASigner((RSAPrivateKey) key.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

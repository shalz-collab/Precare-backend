package com.precare.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * BCrypt for all new passwords. Also verifies the original backend's {@code salt$sha256hex} hashes
 * so migrated users can still log in; those hashes are upgraded to BCrypt on first successful login.
 */
@Component
public class PasswordHasher {

    private final PasswordEncoder encoder;

    public PasswordHasher(PasswordEncoder encoder) {
        this.encoder = encoder;
    }

    public String hash(String raw) {
        return encoder.encode(raw);
    }

    public boolean matches(String raw, String stored) {
        if (stored == null || stored.isEmpty()) {
            return false;
        }
        if (isLegacy(stored)) {
            int sep = stored.indexOf('$');
            String salt = stored.substring(0, sep);
            String digest = stored.substring(sep + 1);
            byte[] expected = sha256Hex(salt + ":" + raw).getBytes(StandardCharsets.US_ASCII);
            return MessageDigest.isEqual(expected, digest.getBytes(StandardCharsets.US_ASCII));
        }
        return encoder.matches(raw, stored);
    }

    public boolean isLegacy(String stored) {
        return stored != null && !stored.startsWith("$2") && stored.indexOf('$') > 0;
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

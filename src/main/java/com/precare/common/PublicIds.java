package com.precare.common;

import java.security.SecureRandom;

/**
 * Opaque, non-sequential public identifiers such as {@code usr_k3J9...} or {@code rep_Qa81...}.
 * Clients only ever see these, never database row ids, so records cannot be enumerated.
 * The prefixes match the ones the original backend used, so existing clients need no change.
 */
public final class PublicIds {

    public static final String USER = "usr_";
    public static final String REPORT = "rep_";
    public static final String APPOINTMENT = "apt_";
    public static final String EMERGENCY = "emg_";
    public static final String TWIN = "twin_";

    private static final char[] ALPHABET =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private PublicIds() {
    }

    public static String newId(String prefix) {
        StringBuilder sb = new StringBuilder(prefix);
        for (int i = 0; i < 20; i++) {
            sb.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    public static String randomToken(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }
}

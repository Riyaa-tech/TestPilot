package io.testpilot.backend.project;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Project tokens for the GitHub Action, e.g. {@code tp_Jm3...}: 32 random bytes. The token is shown
 * once; only its SHA-256 hash is stored, so a database leak does not reveal usable tokens.
 */
public final class ProjectTokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    private ProjectTokens() {
    }

    public static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "tp_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hint(String token) {
        return token.substring(token.length() - 4);
    }
}

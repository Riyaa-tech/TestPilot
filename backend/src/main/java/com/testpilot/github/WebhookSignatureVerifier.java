package com.testpilot.github;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks GitHub's {@code X-Hub-Signature-256} header.
 *
 * <p>GitHub signs every webhook body with HMAC-SHA256, using the webhook secret that only
 * GitHub and TestPilot know. The header looks like {@code sha256=5c1f...}. If anyone else sends
 * a request (or changes a single byte of a real one), the signature won't match.
 *
 * <p>Rules (from GitHub's "Validating webhook deliveries" guide):
 * <ul>
 *   <li>sign the <b>raw</b> body bytes, before any JSON parsing;</li>
 *   <li>compare in <b>constant time</b> ({@link MessageDigest#isEqual}), so an attacker can't
 *       guess the signature byte by byte from response times;</li>
 *   <li>no secret configured → reject everything (fail closed).</li>
 * </ul>
 */
public final class WebhookSignatureVerifier {

    private static final String PREFIX = "sha256=";
    private static final String ALGORITHM = "HmacSHA256";

    private final byte[] secret;

    public WebhookSignatureVerifier(String secret) {
        this.secret = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
    }

    /** True only if a secret is configured and the header is a valid signature of {@code body}. */
    public boolean isValid(byte[] body, String signatureHeader) {
        if (secret.length == 0 || body == null || signatureHeader == null
                || !signatureHeader.startsWith(PREFIX)) {
            return false;
        }
        byte[] expected = PREFIX.concat(sign(body)).getBytes(StandardCharsets.US_ASCII);
        byte[] received = signatureHeader.getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, received);
    }

    public boolean isConfigured() {
        return secret.length > 0;
    }

    /** Lower-case hex HMAC-SHA256 of {@code body} (exposed for tests and tools). */
    public String sign(byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}

package com.payledger.webhook;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * HMAC-SHA256 signer and constant-time verifier for webhook payloads.
 */
public final class HmacSigner {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String PREFIX = "sha256=";

    private HmacSigner() {
    }

    public static String signHex(String secret, String rawBody) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            byte[] digest = mac.doFinal(rawBody.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }

    public static String signHeader(String secret, String rawBody) {
        return PREFIX + signHex(secret, rawBody);
    }

    public static boolean verifyConstantTime(String secret, String rawBody, String providedHeader) {
        if (secret == null || secret.isBlank() || rawBody == null || providedHeader == null || providedHeader.isBlank()) {
            return false;
        }
        String normalized = providedHeader.trim().toLowerCase();
        if (normalized.startsWith(PREFIX)) {
            normalized = normalized.substring(PREFIX.length());
        }
        String expected = signHex(secret, rawBody);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                normalized.getBytes(StandardCharsets.UTF_8)
        );
    }
}

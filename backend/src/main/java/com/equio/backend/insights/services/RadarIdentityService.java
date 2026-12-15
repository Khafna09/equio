package com.equio.backend.insights.services;

import com.equio.backend.shared.security.SensitiveDataHasher;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Generates opaque, versioned, per-account HMAC identifiers using Equio's existing
 * SensitiveDataHasher under a dedicated "spending-radar" domain (no extra secrets).
 */
@Service
public class RadarIdentityService {
    private static final String DOMAIN = "spending-radar";
    private static final String VERSION_PREFIX = "v1_";

    private final SensitiveDataHasher hasher;

    public RadarIdentityService(SensitiveDataHasher hasher) {
        this.hasher = hasher;
    }

    public String patternId(long userId, String canonicalIdentity) {
        return VERSION_PREFIX + hasher.hash(DOMAIN + ":pattern:v1:" + userId + ":" + canonicalIdentity);
    }

    public String semanticDecisionFingerprint(
            long userId,
            String normalizerVersion,
            String modelName,
            String promptVersion,
            boolean shadowOnly,
            String candidateKey,
            String groupKey,
            String categoryContext
    ) {
        String cat = categoryContext != null ? categoryContext : "";
        String payload = DOMAIN + ":sem:v2:" + (shadowOnly ? "shadow:" : "live:") + userId + ":" + normalizerVersion + ":" + modelName + ":"
                + promptVersion + ":" + candidateKey + "->" + groupKey + ":" + cat;
        return VERSION_PREFIX + hasher.hash(payload);
    }

    public static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}

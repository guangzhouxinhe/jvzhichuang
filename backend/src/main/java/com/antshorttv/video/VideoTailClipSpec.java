package com.antshorttv.video;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

record VideoTailClipSpec(
    long tenantId, long projectId, long sourceResultId, String sourceFingerprint,
    BigDecimal startSeconds, BigDecimal endSeconds, boolean keepAudio
) {
    private static final BigDecimal LENGTH = new BigDecimal("2");
    private static final String RECIPE = "tail2s-v1";

    VideoTailClipSpec {
        if (tenantId <= 0 || projectId <= 0 || sourceResultId <= 0
            || sourceFingerprint == null || sourceFingerprint.isBlank()
            || startSeconds == null || endSeconds == null || startSeconds.signum() < 0
            || endSeconds.subtract(startSeconds).compareTo(LENGTH) != 0) {
            throw new IllegalArgumentException("Invalid tail clip source or range");
        }
        startSeconds = startSeconds.stripTrailingZeros();
        endSeconds = endSeconds.stripTrailingZeros();
    }

    static VideoTailClipSpec of(Long tenantId, Long projectId, Long resultId,
        String fingerprint, BigDecimal actualDuration, boolean keepAudio) {
        if (tenantId == null || projectId == null || resultId == null
            || actualDuration == null || actualDuration.compareTo(LENGTH) < 0) {
            throw new IllegalArgumentException("Tail reference requires a valid source of at least two seconds");
        }
        return new VideoTailClipSpec(tenantId, projectId, resultId, fingerprint,
            actualDuration.subtract(LENGTH), actualDuration, keepAudio);
    }

    BigDecimal durationSeconds() {
        return endSeconds.subtract(startSeconds);
    }

    String cacheKey() {
        String identity = RECIPE + ":" + tenantId + ":" + projectId + ":" + sourceResultId
            + ":" + startSeconds.toPlainString() + ":" + endSeconds.toPlainString()
            + ":" + keepAudio + ":" + sourceFingerprint;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

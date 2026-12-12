package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class VideoTailClipSpecTest {
    @Test
    void usesActualDurationWithoutRoundingAwayTheTail() {
        var clip = VideoTailClipSpec.of(1L, 2L, 3L, "source-sha256", new BigDecimal("14.125"), false);

        assertThat(clip.startSeconds()).isEqualByComparingTo("12.125");
        assertThat(clip.endSeconds()).isEqualByComparingTo("14.125");
        assertThat(clip.durationSeconds()).isEqualByComparingTo("2");
    }

    @Test
    void acceptsExactlyTwoSecondsAndRejectsShortOrMissingDuration() {
        var clip = VideoTailClipSpec.of(1L, 2L, 3L, "source-sha256", new BigDecimal("2.000"), false);
        assertThat(clip.startSeconds()).isEqualByComparingTo("0");
        for (BigDecimal duration : new BigDecimal[] {null, new BigDecimal("1.999"), BigDecimal.ZERO}) {
            assertThatThrownBy(() -> VideoTailClipSpec.of(1L, 2L, 3L, "source-sha256", duration, false))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void reusesEquivalentDurationsButSeparatesSourceAudioAndOwnership() {
        var original = VideoTailClipSpec.of(1L, 2L, 3L, "abc", new BigDecimal("14.0"), false);
        var equivalent = VideoTailClipSpec.of(1L, 2L, 3L, "abc", new BigDecimal("14.000"), false);
        assertThat(original.cacheKey()).isEqualTo(equivalent.cacheKey());
        assertThat(original.cacheKey()).matches("[a-f0-9]{64}");
        assertThat(original.cacheKey()).isNotEqualTo(
            VideoTailClipSpec.of(1L, 2L, 3L, "abc", new BigDecimal("14"), true).cacheKey());
        assertThat(original.cacheKey()).isNotEqualTo(
            VideoTailClipSpec.of(1L, 2L, 4L, "abc", new BigDecimal("14"), false).cacheKey());
        assertThat(original.cacheKey()).isNotEqualTo(
            VideoTailClipSpec.of(1L, 2L, 3L, "changed", new BigDecimal("14"), false).cacheKey());
        assertThat(original.cacheKey()).isNotEqualTo(
            VideoTailClipSpec.of(1L, 9L, 3L, "abc", new BigDecimal("14"), false).cacheKey());
        assertThat(original.cacheKey()).isNotEqualTo(
            VideoTailClipSpec.of(9L, 2L, 3L, "abc", new BigDecimal("14"), false).cacheKey());
    }

    @Test
    void rejectsIncompleteSourceIdentity() {
        assertThatThrownBy(() -> VideoTailClipSpec.of(null, 2L, 3L, "abc", BigDecimal.TEN, false))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VideoTailClipSpec.of(1L, 0L, 3L, "abc", BigDecimal.TEN, false))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VideoTailClipSpec.of(1L, 2L, -1L, "abc", BigDecimal.TEN, false))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VideoTailClipSpec.of(1L, 2L, 3L, " ", BigDecimal.TEN, false))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

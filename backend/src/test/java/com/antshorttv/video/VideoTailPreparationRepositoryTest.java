package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class VideoTailPreparationRepositoryTest {
    @Autowired JdbcTemplate jdbc;

    @Test
    void failedProbeRequiresScopedExplicitRetry() {
        var repository = new VideoTailPreparationRepository(jdbc);
        var now = LocalDateTime.of(2026, 11, 29, 19, 0);
        long id = repository.enqueue(21L, 22L, 23L, 24L, false, 29L, now);
        assertThat(repository.available(now)).contains(id);
        repository.claim(id, "owner", now);
        assertThat(repository.available(now)).doesNotContain(id);
        assertThat(repository.fail(id, "wrong", now)).isFalse();
        assertThat(repository.fail(id, "owner", now)).isTrue();
        assertThat(repository.available(now.plusMinutes(20))).doesNotContain(id);
        assertThat(repository.retry(21L, 22L, 999L, id, now)).isFalse();
        assertThat(repository.retry(21L, 22L, 23L, id, now)).isTrue();
        assertThat(repository.available(now)).contains(id);
    }

    @Test
    void fencesExpiredProbeAndBindsOnlyMatchingClip() {
        var repository = new VideoTailPreparationRepository(jdbc);
        var clips = new VideoTailClipRepository(jdbc);
        var now = LocalDateTime.of(2026, 11, 29, 18, 0);
        long id = repository.enqueue(11L, 12L, 13L, 14L, false, 19L, now);
        assertThat(repository.claim(id, "first", now)).isTrue();
        assertThat(repository.claim(id, "second", now)).isFalse();
        assertThat(repository.owned(id, "first", now).createdBy()).isEqualTo(19L);
        long foreign = clips.prepare(VideoTailClipSpec.of(11L, 12L, 99L, "etag", java.math.BigDecimal.TEN, false),
            "materials/11/12/foreign.mp4", 19L, now);
        assertThat(repository.bind(id, "first", foreign, now)).isFalse();
        long clip = clips.prepare(VideoTailClipSpec.of(11L, 12L, 14L, "etag", java.math.BigDecimal.TEN, false),
            "materials/11/12/source.mp4", 19L, now);
        assertThat(repository.claim(id, "second", now.plusMinutes(11))).isTrue();
        assertThat(repository.bind(id, "first", clip, now.plusMinutes(11))).isFalse();
        assertThat(repository.bind(id, "second", clip, now.plusMinutes(11))).isTrue();
        assertThat(repository.status(11L, 12L, 13L, id).clipId()).isEqualTo(clip);
        assertThat(repository.claim(id, "third", now.plusMinutes(30))).isFalse();
    }

    @Test
    void deduplicatesFrozenRequestsAndSeparatesAudioPolicy() {
        var repository = new VideoTailPreparationRepository(jdbc);
        var now = LocalDateTime.of(2026, 11, 29, 16, 0);
        long id = repository.enqueue(1L, 2L, 3L, 4L, false, 9L, now);
        assertThat(repository.enqueue(1L, 2L, 3L, 4L, false, 10L, now)).isEqualTo(id);
        assertThat(repository.enqueue(1L, 2L, 3L, 4L, true, 9L, now)).isNotEqualTo(id);
        assertThat(repository.status(1L, 2L, 3L, id).status()).isEqualTo("PENDING");
        assertThat(repository.status(1L, 2L, 999L, id)).isNull();
        assertThat(repository.status(999L, 2L, 3L, id)).isNull();
        assertThat(repository.find(1L, 2L, 3L, 4L, false).id()).isEqualTo(id);
        assertThat(repository.find(1L, 2L, 3L, 4L, true).id()).isNotEqualTo(id);
        assertThat(repository.find(999L, 2L, 3L, 4L, false)).isNull();
        assertThat(repository.find(1L, 999L, 3L, 4L, false)).isNull();
        assertThat(repository.find(1L, 2L, 999L, 4L, false)).isNull();
        assertThat(repository.find(1L, 2L, 3L, 999L, false)).isNull();
        assertThat(jdbc.queryForObject("select created_by from video_tail_preparation where id=?", Long.class, id))
            .isEqualTo(9L);
    }
}

package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class VideoTailClipRepositoryTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired VideoTailClipRepository managedRepository;

    @Test
    void resetsMissingStagingOnlyForTheLiveOwner() {
        var now = LocalDateTime.of(2026, 12, 1, 12, 0);
        long id = managedRepository.prepare(VideoTailClipSpec.of(171L, 172L, 173L, "missing", BigDecimal.TEN, false),
            "materials/171/172/video.mp4", 1L, now);
        managedRepository.claim(id, "owner", now, Duration.ofMinutes(1));
        jdbc.update("update video_tail_clip set status='UPLOADED',staging_key='missing',staging_etag='etag' where id=?", id);
        assertThat(managedRepository.resetMissingUpload(id, "other", now)).isFalse();
        assertThat(managedRepository.resetMissingUpload(id, "owner", now.plusMinutes(2))).isFalse();
        assertThat(managedRepository.resetMissingUpload(id, "owner", now)).isTrue();
        assertThat(managedRepository.owned(id, "owner", now).staged()).isNull();
    }

    @Test
    void rejectsForeignKeysAndSourceKeyChangesUnderSameIdentity() {
        var now = LocalDateTime.of(2026, 12, 2, 12, 0);
        var spec = VideoTailClipSpec.of(161L, 162L, 163L, "identity", BigDecimal.TEN, false);
        for (String key : java.util.List.of("materials/161/999/video.mp4", "materials/161/162/../video.mp4")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> managedRepository.prepare(spec, key, 1L, now))
                .isInstanceOf(IllegalArgumentException.class);
        }
        long id = managedRepository.prepare(spec, "materials/161/162/original.mp4", 1L, now);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> managedRepository.prepare(
            spec, "materials/161/162/replacement.mp4", 1L, now)).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select source_key from video_tail_clip where id=?", String.class, id))
            .isEqualTo("materials/161/162/original.mp4");
    }

    @Test
    void renewsOnlyLiveOwnedLeaseWithoutRevivingExpiredWorker() {
        var now = LocalDateTime.of(2026, 12, 1, 12, 0);
        long id = managedRepository.prepare(VideoTailClipSpec.of(151L, 152L, 153L, "renew", BigDecimal.TEN, false),
            "materials/151/152/video.mp4", 1L, now);
        managedRepository.claim(id, "owner", now, Duration.ofMinutes(1));
        assertThat(managedRepository.renew(id, "other", now.plusSeconds(30), Duration.ofMinutes(2))).isFalse();
        assertThat(managedRepository.renew(id, "owner", now.plusSeconds(30), Duration.ofMinutes(2))).isTrue();
        assertThat(managedRepository.claim(id, "other", now.plusMinutes(1), Duration.ofMinutes(1))).isFalse();
        assertThat(managedRepository.renew(id, "owner", now.plusMinutes(3), Duration.ofMinutes(2))).isFalse();
        assertThat(managedRepository.claim(id, "other", now.plusMinutes(3), Duration.ofMinutes(1))).isTrue();
        assertThat(managedRepository.renew(id, "owner", now.plusMinutes(3), Duration.ofMinutes(2))).isFalse();
    }

    @Test
    void exposesScopedStatusWithoutStorageKeys() {
        var now = LocalDateTime.of(2026, 11, 29, 17, 0);
        long id = managedRepository.prepare(VideoTailClipSpec.of(141L, 142L, 143L, "status", BigDecimal.TEN, true),
            "materials/141/142/video.mp4", 1L, now);
        var status = managedRepository.status(141L, 142L, id);
        assertThat(status.status()).isEqualTo("PENDING");
        assertThat(status.sourceResultId()).isEqualTo(143L);
        assertThat(status.keepAudio()).isTrue();
        assertThat(status.materialId()).isNull();
        assertThat(managedRepository.status(999L, 142L, id)).isNull();
        assertThat(managedRepository.status(141L, 999L, id)).isNull();
    }

    @Test
    void selectsPendingAndExpiredWorkButNotFailuresOrLiveClaims() {
        var now = LocalDateTime.of(2026, 11, 30, 16, 0);
        long pending = managedRepository.prepare(VideoTailClipSpec.of(131L, 132L, 133L, "pending", BigDecimal.TEN, false),
            "materials/131/132/video.mp4", 1L, now);
        long expired = managedRepository.prepare(VideoTailClipSpec.of(131L, 132L, 134L, "expired", BigDecimal.TEN, false),
            "materials/131/132/video.mp4", 1L, now);
        long live = managedRepository.prepare(VideoTailClipSpec.of(131L, 132L, 135L, "live", BigDecimal.TEN, false),
            "materials/131/132/video.mp4", 1L, now);
        long failed = managedRepository.prepare(VideoTailClipSpec.of(131L, 132L, 136L, "failed", BigDecimal.TEN, false),
            "materials/131/132/video.mp4", 1L, now);
        managedRepository.claim(expired, "expired", now.minusMinutes(2), Duration.ofMinutes(1));
        managedRepository.claim(live, "live", now, Duration.ofMinutes(1));
        managedRepository.claim(failed, "failed", now, Duration.ofMinutes(1));
        managedRepository.fail(failed, "failed", "failure", now);
        assertThat(managedRepository.available(now, 100)).contains(pending, expired).doesNotContain(live, failed);
        assertThat(managedRepository.available(now, 1)).hasSize(1);
    }

    @Test
    void freezesCreatorAndRejectsMissingIdentity() {
        var now = LocalDateTime.of(2026, 11, 29, 16, 0);
        var spec = VideoTailClipSpec.of(121L, 122L, 123L, "creator", BigDecimal.TEN, false);
        String key = "materials/121/122/video.mp4";
        long id = managedRepository.prepare(spec, key, 99L, now);
        assertThat(managedRepository.prepare(spec, key, 100L, now)).isEqualTo(id);
        assertThat(jdbc.queryForObject("select created_by from video_tail_clip where id=?", Long.class, id)).isEqualTo(99L);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> managedRepository.prepare(spec, key, 0L, now))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsForeignStagingAndInvalidMediaBeforePersistingCheckpoint() {
        var now = LocalDateTime.of(2026, 11, 29, 15, 0);
        long id = managedRepository.prepare(VideoTailClipSpec.of(111L, 112L, 113L, "validation", BigDecimal.TEN, false),
            "materials/111/112/videos/source/original.mp4", 1L, now);
        managedRepository.claim(id, "owner", now, Duration.ofMinutes(2));
        var foreign = new com.antshorttv.storage.StoredObject(
            "materials/111/999/uploads/202611/clip-" + id + "-v1/v1/original.mp4", 123, "video/mp4", "etag", "STANDARD");
        var correct = new com.antshorttv.storage.StoredObject(
            "materials/111/112/uploads/202611/clip-" + id + "-v1/v1/original.mp4", 123, "video/mp4", "etag", "STANDARD");
        var valid = new VideoTailClipProcessor.MediaInfo(new BigDecimal("2"), 160, 90, "24/1", false);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> managedRepository.uploaded(
            id, "owner", foreign, "c".repeat(64), valid, now.plusSeconds(1)))
            .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> managedRepository.uploaded(
            id, "owner", correct, "c".repeat(64),
            new VideoTailClipProcessor.MediaInfo(new BigDecimal("1.9"), 160, 90, "24/1", false), now.plusSeconds(1)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select status from video_tail_clip where id=?", String.class, id)).isEqualTo("CUTTING");
    }

    @Test
    void publishesOneMaterialOnlyAfterCopyAndWithLiveOwnership() {
        var now = LocalDateTime.of(2026, 11, 29, 14, 0);
        long id = managedRepository.prepare(VideoTailClipSpec.of(101L, 102L, 103L, "publish", BigDecimal.TEN, false),
            "materials/101/102/videos/source/original.mp4", 1L, now);
        managedRepository.claim(id, "owner", now, Duration.ofMinutes(2));
        var staging = new com.antshorttv.storage.StoredObject(
            "materials/101/102/uploads/202611/clip-" + id + "-v1/v1/original.mp4",
            123, "video/mp4", "stage", "STANDARD");
        var output = new com.antshorttv.storage.StoredObject(
            "materials/101/102/video-clips/202611/" + id + "/v1/original.mp4",
            123, "video/mp4", "final", "STANDARD");
        assertThat(managedRepository.complete(id, "owner", output, now.plusSeconds(1))).isNull();
        assertThat(managedRepository.preview(101L, 102L, id)).isNull();
        managedRepository.uploaded(id, "owner", staging, "b".repeat(64),
            new VideoTailClipProcessor.MediaInfo(new BigDecimal("2"), 160, 90, "24/1", false), now.plusSeconds(2));
        var invalidOutput = new com.antshorttv.storage.StoredObject(output.key(), 999, "video/mp4", "final", "STANDARD");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            managedRepository.complete(id, "owner", invalidOutput, now.plusSeconds(3)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select count(*) from material where storage_path=?", Integer.class, output.key())).isZero();
        assertThat(jdbc.queryForObject("select status from video_tail_clip where id=?", String.class, id)).isEqualTo("UPLOADED");
        assertThat(managedRepository.complete(id, "wrong", output, now.plusSeconds(3))).isNull();
        Long materialId = managedRepository.complete(id, "owner", output, now.plusSeconds(3));
        assertThat(materialId).isNotNull();
        var preparations = new VideoTailPreparationRepository(jdbc);
        long preparation = preparations.enqueue(101L, 102L, 104L, 103L, false, 1L, now);
        preparations.claim(preparation, "probe", now);
        preparations.bind(preparation, "probe", id, now);
        assertThat(managedRepository.readyFor(101L, 102L, 104L, 103L, false).materialId()).isEqualTo(materialId);
        assertThat(managedRepository.readyFor(101L, 102L, 104L, 103L, true)).isNull();
        assertThat(managedRepository.readyFor(101L, 102L, 999L, 103L, false)).isNull();
        assertThat(managedRepository.readyFor(101L, 999L, 104L, 103L, false)).isNull();
        assertThat(managedRepository.preview(101L, 102L, id)).isEqualTo("/" + output.key());
        assertThat(managedRepository.preview(101L, 999L, id)).isNull();
        assertThat(jdbc.queryForObject("select created_by from material where id=?", Long.class, materialId)).isEqualTo(1L);
        assertThat(managedRepository.complete(id, "owner", output, now.plusSeconds(4))).isEqualTo(materialId);
        assertThat(jdbc.queryForObject("select count(*) from material where storage_path=?", Integer.class, output.key())).isOne();
        assertThat(jdbc.queryForObject("select status from video_tail_clip where id=?", String.class, id)).isEqualTo("READY");
        jdbc.update("update material set status='DELETED' where id=?", materialId);
        assertThat(managedRepository.preview(101L, 102L, id)).isNull();
        assertThat(managedRepository.readyFor(101L, 102L, 104L, 103L, false)).isNull();
        jdbc.update("update material set status='ACTIVE',deleted_at=? where id=?", now, materialId);
        assertThat(managedRepository.preview(101L, 102L, id)).isNull();
        assertThat(managedRepository.readyFor(101L, 102L, 104L, 103L, false)).isNull();
    }

    @Test
    void persistsUploadCheckpointForCopyOnlyRetry() {
        var repository = new VideoTailClipRepository(jdbc);
        var now = LocalDateTime.of(2026, 11, 29, 13, 0);
        long id = repository.prepare(VideoTailClipSpec.of(91L, 92L, 93L, "checkpoint", BigDecimal.TEN, false),
            "materials/91/92/videos/source/original.mp4", 1L, now);
        assertThat(repository.claim(id, "worker", now, Duration.ofMinutes(2))).isTrue();
        var staged = new com.antshorttv.storage.StoredObject(
            "materials/91/92/uploads/202611/clip-" + id + "-v1/v1/original.mp4",
            123L, "video/mp4", "etag", "STANDARD");
        var media = new VideoTailClipProcessor.MediaInfo(new BigDecimal("2"), 160, 90, "24/1", false);
        assertThat(repository.uploaded(id, "wrong-worker", staged, "a".repeat(64), media, now.plusSeconds(1))).isFalse();
        assertThat(repository.uploaded(id, "worker", staged, "a".repeat(64), media, now.plusSeconds(1))).isTrue();
        assertThat(repository.fail(id, "worker", "copy failed", now.plusSeconds(2))).isTrue();
        assertThat(repository.retry(91L, 92L, id, now.plusSeconds(3))).isTrue();
        var row = jdbc.queryForMap("select * from video_tail_clip where id=?", id);
        assertThat(row.get("status")).isEqualTo("UPLOADED");
        assertThat(row.get("staging_key")).isEqualTo(staged.key());
        assertThat(row.get("staging_etag")).isEqualTo("etag");
        assertThat(row.get("content_hash")).isEqualTo("a".repeat(64));
    }

    @Test
    void deduplicatesPreparationAndFencesExpiredWorkers() {
        var repository = new VideoTailClipRepository(jdbc);
        var spec = VideoTailClipSpec.of(81L, 82L, 83L, "fixture", BigDecimal.TEN, false);
        var now = LocalDateTime.of(2026, 11, 29, 12, 0);
        long id = repository.prepare(spec, "materials/81/82/videos/source/original.mp4", 1L, now);
        assertThat(repository.prepare(spec, "materials/81/82/videos/source/original.mp4", 1L, now.plusDays(1)))
            .isEqualTo(id);
        assertThat(repository.claim(id, "first", now, Duration.ofMinutes(2))).isTrue();
        assertThat(repository.claim(id, "second", now.plusSeconds(1), Duration.ofMinutes(2))).isFalse();
        assertThat(repository.claim(id, "second", now.plusMinutes(3), Duration.ofMinutes(2))).isTrue();
        assertThat(repository.fail(id, "first", "stale", now.plusMinutes(3))).isFalse();
        assertThat(repository.fail(id, "second", "copy unavailable", now.plusMinutes(3))).isTrue();
        assertThat(jdbc.queryForObject("select status from video_tail_clip where id=?", String.class, id))
            .isEqualTo("FAILED");
        assertThat(repository.claim(id, "third", now.plusMinutes(4), Duration.ofMinutes(2))).isFalse();
        assertThat(repository.retry(81L, 999L, id, now.plusMinutes(4))).isFalse();
        assertThat(repository.retry(81L, 82L, id, now.plusMinutes(4))).isTrue();
        assertThat(repository.claim(id, "third", now.plusMinutes(4), Duration.ofMinutes(2))).isTrue();
    }
}

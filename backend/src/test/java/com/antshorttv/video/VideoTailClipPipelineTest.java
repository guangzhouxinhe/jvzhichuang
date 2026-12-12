package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.support.OfflineMediaTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class VideoTailClipPipelineTest extends OfflineMediaTestSupport {
    @TempDir Path directory;
    @org.springframework.boot.test.mock.mockito.SpyBean VideoTailClipRepository repository;
    @org.springframework.boot.test.mock.mockito.SpyBean VideoTailClipStorage clips;
    @Autowired ObjectStorageService storage;
    @Autowired JdbcTemplate jdbc;
    @Autowired VideoTailPreparationRepository preparations;
    @Autowired VideoContinuationSourceService sources;
    @Autowired VideoTailClipCleanup cleanup;
    @Autowired VideoContinuationRunRepository runs;

    @org.junit.jupiter.api.Test
    void stagingReplayAcceptsOnlyIdenticalBytes() throws Exception {
        var date = java.time.LocalDate.of(2026, 11, 29);
        Path file = Files.write(directory.resolve("staging.mp4"), new byte[]{1, 2, 3});
        var staged = clips.stage(801L, 802L, 999L, "v1", date, file);
        assertThat(clips.stage(801L, 802L, 999L, "v1", date, file)).isEqualTo(staged);
        Files.write(file, new byte[]{4, 5, 6});
        assertThatThrownBy(() -> clips.stage(801L, 802L, 999L, "v1", date, file))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(storedObjectBytes(staged.key())).containsExactly(1, 2, 3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "COPY", "REGISTER", "CHECKPOINT", "EXPIRED", "CLEANED"})
    void cutsCopiesAndRegistersOneImmutableMaterialWithoutChangingSource(String failure) throws Exception {
        String ffmpeg = System.getProperty("test.ffmpeg", "ffmpeg");
        var processor = spy(new VideoTailClipProcessor(ffmpeg, System.getProperty("test.ffprobe", "ffprobe"),
            Duration.ofSeconds(30), new ObjectMapper()));
        Path source = directory.resolve("fixture.mp4");
        Path log = directory.resolve("fixture.log");
        Process process = new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i",
            "color=c=blue:s=160x90:r=24:d=4", "-c:v", "libx264", "-pix_fmt", "yuv420p", source.toString())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).withFailMessage(Files.readString(log)).isZero();
        } finally {
            process.destroyForcibly();
        }
        byte[] original = Files.readAllBytes(source);
        String key = "materials/801/802/videos/source.mp4";
        putStoredObject(key, original, "video/mp4");
        long sourceId = switch (failure) {
            case "COPY" -> 804L; case "REGISTER" -> 805L; case "CHECKPOINT" -> 806L; case "EXPIRED" -> 807L; case "CLEANED" -> 808L; default -> 803L;
        };
        var spec = VideoTailClipSpec.of(801L, 802L, sourceId, storage.metadata(key).eTag(),
            processor.probe(source).durationSeconds(), false);
        long predecessor = sourceId * 10;
        long current = predecessor + 1;
        for (int index = 0; index < 2; index++) {
            jdbc.update("""
                insert into storyboard (id,tenant_id,project_id,episode_no,shot_no,visual_description,
                    status,created_by,created_at,updated_at)
                values (?,801,802,?,?,'fixture','DRAFT',1,now(),now())
                """, predecessor + index, sourceId, index + 1);
        }
        jdbc.update("""
            insert into ai_video_task (id,tenant_id,project_id,storyboard_id,provider_code,model,
                prompt,duration_seconds,aspect_ratio,status,created_by,created_at,updated_at)
            values (?,801,802,?,'mock','mock','fixture',5,'16:9','SUCCEEDED',1,now(),now())
            """, sourceId, predecessor);
        jdbc.update("""
            insert into ai_video_result (id,tenant_id,project_id,task_id,storyboard_id,video_url,
                storage_path,duration_seconds,is_selected,status,created_at,updated_at)
            values (?,801,802,?,?,'/video',?,5,false,'ACTIVE',now(),now())
            """, sourceId, sourceId, predecessor, key);
        Long runId = null;
        if ("NONE".equals(failure)) {
            var now = LocalDateTime.now(Clock.systemUTC());
            runId = runs.create(801, 802, (int) sourceId, 1, java.math.BigDecimal.TEN, java.util.List.of(
                new VideoContinuationRunRepository.Shot(predecessor, null, null, true, false, null, "{}", null),
                new VideoContinuationRunRepository.Shot(current, predecessor, null, false, false, null, "{}", null)), now);
            jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=? where run_id=? and storyboard_id=?",
                sourceId, runId, predecessor);
            assertThat(runs.claim(801, 802, runId, "too-early", now)).isNull();
            assertThat(runs.reconcile(801, 802, runId, predecessor, sourceId, now)).isTrue();
            runs.bindPredecessor(801, 802, runId, current);
            var next = runs.claim(801, 802, runId, "next-shot", now);
            assertThat(next.storyboardId()).isEqualTo(current);
            assertThat(next.sourceResultId()).isEqualTo(sourceId);
            assertThat(repository.readyFor(801, 802, current, sourceId, false)).isNull();
        }
        long preparation = preparations.enqueue(801, 802, current, sourceId, false, 1,
            LocalDateTime.now(Clock.systemUTC()));
        var probe = new VideoTailPreparationWorker(preparations, repository, sources, storage, processor,
            Clock.systemUTC(), directory.resolve("probe"));
        Long prepared = probe.process(preparation);
        assertThat(prepared).isNotNull();
        long id = prepared;
        assertThat(preparations.status(801, 802, current, preparation).clipId()).isEqualTo(id);
        assertThat(preparations.status(801, 802, current, preparation).status()).isEqualTo("PREPARED");
        assertThat(jdbc.queryForObject("select end_seconds from video_tail_clip where id=?", java.math.BigDecimal.class, id))
            .isEqualByComparingTo("4");
        assertThat(probe.process(preparation)).isNull();
        try (var files = Files.list(directory.resolve("probe"))) { assertThat(files).isEmpty(); }
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(),
            directory.resolve("work"));

        byte[][] copiedBeforeFailure = {null};
        if (!"NONE".equals(failure)) {
            if (java.util.Set.of("COPY", "EXPIRED", "CLEANED").contains(failure)) {
                doThrow(new IllegalStateException("Copy unavailable")).when(clips)
                    .promote(eq(801L), eq(802L), eq(id), eq("v1"), any(), any());
            } else if ("CHECKPOINT".equals(failure)) {
                doThrow(new IllegalStateException("Checkpoint unavailable")).when(repository)
                    .uploaded(eq(id), anyString(), any(), anyString(), any(), any());
            } else {
                doAnswer(call -> {
                    var copied = call.getArgument(2, com.antshorttv.storage.StoredObject.class);
                    copiedBeforeFailure[0] = storedObjectBytes(copied.key());
                    throw new IllegalStateException("Registration unavailable");
                }).when(repository).complete(eq(id), anyString(), any(), any());
            }
            assertThatThrownBy(() -> worker.process(id)).isInstanceOf(IllegalStateException.class);
            assertThat(repository.status(801L, 802L, id).status()).isEqualTo("FAILED");
            assertThat(repository.status(801L, 802L, id).materialId()).isNull();
            String staging = jdbc.queryForObject("select staging_key from video_tail_clip where id=?", String.class, id);
            if ("CHECKPOINT".equals(failure)) assertThat(staging).isNull();
            else assertThat(storedObjectBytes(staging)).isNotEmpty();
            if ("EXPIRED".equals(failure)) {
                storage.delete(staging);
                assertThat(storage.isObjectMissing(staging)).isTrue();
            }
            if ("CLEANED".equals(failure)) {
                assertThat(cleanup.clean(id, LocalDateTime.now(Clock.systemUTC()))).isFalse();
                assertThat(cleanup.clean(id, LocalDateTime.now(Clock.systemUTC()).plusDays(8))).isTrue();
                assertThat(storage.isObjectMissing(staging)).isTrue();
            }
            doCallRealMethod().when(clips).promote(eq(801L), eq(802L), eq(id), eq("v1"), any(), any());
            doCallRealMethod().when(repository).complete(eq(id), anyString(), any(), any());
            doCallRealMethod().when(repository).uploaded(eq(id), anyString(), any(), anyString(), any(), any());
            assertThat(repository.retry(801L, 802L, id, LocalDateTime.now(Clock.systemUTC()))).isTrue();
        }

        var restarted = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(),
            directory.resolve("work"));
        Long materialId = restarted.process(id);

        assertThat(materialId).isNotNull();
        assertThat(repository.status(801L, 802L, id).status()).isEqualTo("READY");
        assertThat(repository.status(801L, 802L, id).materialId()).isEqualTo(materialId);
        if (runId != null) {
            var bound = runs.steps(801, 802, runId).get(1);
            assertThat(bound.sourceResultId()).isEqualTo(sourceId);
            var ready = repository.readyFor(801, 802, current, bound.sourceResultId(), false);
            assertThat(ready).isNotNull();
            assertThat(ready.materialId()).isEqualTo(materialId);
            assertThat(ready.sourceResultId()).isEqualTo(sourceId);
        }
        verify(processor, times(java.util.Set.of("CHECKPOINT", "EXPIRED", "CLEANED").contains(failure) ? 2 : 1)).cut(any(), any(), eq(spec));
        String target = jdbc.queryForObject("select object_key from video_tail_clip where id=?", String.class, id);
        assertThat(target).startsWith("materials/801/802/video-clips/");
        Path result = Files.write(directory.resolve("copied.mp4"), storedObjectBytes(target));
        if ("REGISTER".equals(failure)) assertThat(Files.readAllBytes(result)).isEqualTo(copiedBeforeFailure[0]);
        assertThat(processor.probe(result).durationSeconds()).isBetween(
            new java.math.BigDecimal("2"), new java.math.BigDecimal("2.05"));
        assertThat(storedObjectBytes(key)).isEqualTo(original);
        assertThat(worker.process(id)).isNull();
        assertThat(repository.status(801L, 802L, id).materialId()).isEqualTo(materialId);
        try (var files = Files.list(directory.resolve("work"))) { assertThat(files).isEmpty(); }
        assertThat(cleanup.clean(id, LocalDateTime.now(Clock.systemUTC()))).isTrue();
        assertThat(cleanup.clean(id, LocalDateTime.now(Clock.systemUTC()))).isFalse();
        assertThat(storedObjectBytes(target)).isEqualTo(Files.readAllBytes(result));
        assertThat(storedObjectBytes(key)).isEqualTo(original);
    }
}

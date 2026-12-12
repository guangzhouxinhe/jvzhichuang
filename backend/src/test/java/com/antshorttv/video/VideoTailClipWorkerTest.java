package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.storage.StoredObject;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;

class VideoTailClipWorkerTest {
    @TempDir Path directory;

    @Test
    void resumesPersistedUploadWithoutDownloadingOrCuttingAgain() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var clock = Clock.fixed(Instant.parse("2026-11-29T01:00:00Z"), ZoneOffset.UTC);
        var now = LocalDateTime.now(clock);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "etag", BigDecimal.TEN, false);
        var staged = new StoredObject("materials/1/2/uploads/202611/clip-7-v1/v1/original.mp4",
            123L, "video/mp4", "etag", "STANDARD");
        var result = new StoredObject("materials/1/2/video-clips/202611/7/v1/original.mp4",
            123L, "video/mp4", "result", "STANDARD");
        when(repository.claim(eq(7L), anyString(), eq(now), any())).thenReturn(true);
        when(repository.renew(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), eq(now))).thenReturn(
            new VideoTailClipRepository.Work(7L, spec, "source", now.toLocalDate(), staged));
        when(clips.promote(1L, 2L, 7L, "v1", now.toLocalDate(), staged)).thenReturn(result);
        when(repository.complete(eq(7L), anyString(), eq(result), eq(now))).thenReturn(42L);

        var worker = new VideoTailClipWorker(repository, storage, clips, processor, clock, directory);
        assertThat(worker.process(7L)).isEqualTo(42L);
        verify(storage).isObjectMissing(staged.key());
        verifyNoInteractions(processor);
        verify(clips).promote(1L, 2L, 7L, "v1", now.toLocalDate(), staged);

        clearInvocations(clips, repository);
        when(storage.isObjectMissing(staged.key())).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return false;
        });
        try {
            assertThatThrownBy(() -> worker.process(7L)).isInstanceOf(InterruptedException.class);
            verifyNoInteractions(clips);
            verify(repository, never()).complete(anyLong(), anyString(), any(), any());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void rejectsChangedSourceBeforeCutting() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "original-etag", BigDecimal.TEN, false);
        String key = "materials/1/2/videos/source.mp4";
        when(repository.claim(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailClipRepository.Work(7L, spec, key, java.time.LocalDate.of(2026, 11, 29), null));
        when(storage.metadata(key)).thenReturn(new StoredObject(key, 3L, "video/mp4", "changed", "STANDARD"));
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), directory);

        assertThatThrownBy(() -> worker.process(7L))
            .isInstanceOf(java.io.IOException.class).hasMessageContaining("Source identity changed");
        verify(storage, never()).resource(anyString());
        verifyNoInteractions(clips, processor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void downloadsCutsAndPublishesOnlyAfterSourceRevalidation(boolean cleanupFailure) throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "original-etag", BigDecimal.TEN, false);
        var date = java.time.LocalDate.of(2026, 11, 29);
        String key = "materials/1/2/videos/source.mp4";
        var original = new StoredObject(key, 3L, "video/mp4", "original-etag", "STANDARD");
        var staged = new StoredObject("materials/1/2/uploads/202611/clip-7-v1/v1/original.mp4",
            3L, "video/mp4", "staged", "STANDARD");
        var result = new StoredObject("materials/1/2/video-clips/202611/7/v1/original.mp4",
            3L, "video/mp4", "copied", "STANDARD");
        when(repository.claim(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailClipRepository.Work(7L, spec, key, date, null));
        when(storage.metadata(key)).thenReturn(original);
        when(storage.resource(key)).thenReturn(new ByteArrayResource(new byte[]{1, 2, 3}));
        var media = new VideoTailClipProcessor.MediaInfo(new BigDecimal("2"), 640, 480, "25/1", false);
        when(processor.cut(any(), any(), eq(spec))).thenAnswer(invocation -> {
            assertThat(Files.readAllBytes(invocation.getArgument(0, Path.class))).containsExactly(1, 2, 3);
            Files.write(invocation.getArgument(1, Path.class), new byte[]{4, 5, 6});
            if (cleanupFailure) Files.createFile(invocation.getArgument(1, Path.class).getParent().resolve("extra.tmp"));
            return media;
        });
        when(clips.stage(eq(1L), eq(2L), eq(7L), eq("v1"), eq(date), any())).thenReturn(staged);
        when(repository.uploaded(eq(7L), anyString(), eq(staged), anyString(), eq(media), any())).thenReturn(true);
        when(clips.promote(1L, 2L, 7L, "v1", date, staged)).thenReturn(result);
        when(repository.complete(eq(7L), anyString(), eq(result), any())).thenReturn(42L);
        when(repository.renew(eq(7L), anyString(), any(), any())).thenReturn(true);
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), directory);

        assertThat(worker.process(7L)).isEqualTo(42L);
        var order = inOrder(storage, processor, clips, repository);
        order.verify(storage).metadata(key);
        order.verify(storage).resource(key);
        order.verify(storage).metadata(key);
        order.verify(processor).cut(any(), any(), eq(spec));
        order.verify(clips).stage(eq(1L), eq(2L), eq(7L), eq("v1"), eq(date), any());
        order.verify(repository).uploaded(eq(7L), anyString(), eq(staged), matches("[a-f0-9]{64}"), eq(media), any());
        order.verify(clips).promote(1L, 2L, 7L, "v1", date, staged);
        order.verify(repository).complete(eq(7L), anyString(), eq(result), any());
        if (!cleanupFailure) {
            try (var files = Files.list(directory)) { assertThat(files).isEmpty(); }
        }
    }

    @Test
    void rejectsSourceReplacementDuringDownload() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "original-etag", BigDecimal.TEN, false);
        String key = "materials/1/2/videos/source.mp4";
        when(repository.claim(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailClipRepository.Work(7L, spec, key, java.time.LocalDate.of(2026, 11, 29), null));
        when(storage.metadata(key)).thenReturn(
            new StoredObject(key, 3L, "video/mp4", "original-etag", "STANDARD"),
            new StoredObject(key, 3L, "video/mp4", "replacement-etag", "STANDARD"));
        when(storage.resource(key)).thenReturn(new ByteArrayResource(new byte[]{1, 2, 3}));
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), directory);

        assertThatThrownBy(() -> worker.process(7L))
            .isInstanceOf(java.io.IOException.class).hasMessageContaining("Source identity changed during download");
        verifyNoInteractions(clips, processor);
        verify(repository).fail(eq(7L), anyString(), anyString(), any());
        try (var files = Files.list(directory)) { assertThat(files).isEmpty(); }
    }

    @Test
    void lostLeaseCannotStartCopy() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "etag", BigDecimal.TEN, false);
        var staged = new StoredObject("materials/1/2/uploads/202611/clip-7-v1/v1/original.mp4",
            123L, "video/mp4", "etag", "STANDARD");
        when(repository.claim(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailClipRepository.Work(7L, spec, "source", java.time.LocalDate.of(2026, 11, 29), staged));
        assertThat(new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), directory)
            .process(7L)).isNull();
        verifyNoInteractions(storage, clips, processor);
    }

    @Test
    void preservesProcessingFailureWhenFailureCheckpointCannotBeWritten() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var original = new IllegalStateException("Processing failed");
        var checkpoint = new IllegalStateException("Database unavailable");
        when(repository.claim(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), any())).thenThrow(original);
        doThrow(checkpoint).when(repository).fail(eq(7L), anyString(), anyString(), any());
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), directory);

        assertThatThrownBy(() -> worker.process(7L)).isSameAs(original)
            .satisfies(error -> assertThat(error.getSuppressed()).containsExactly(checkpoint));
        verifyNoInteractions(storage, clips, processor);
    }

    @Test
    void slowDownloadStopsBeforeCuttingOrUploading() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        var start = Instant.parse("2026-11-29T01:00:00Z");
        when(clock.instant()).thenReturn(start);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "etag", BigDecimal.TEN, false);
        String key = "materials/1/2/videos/source.mp4";
        when(repository.claim(eq(7L), anyString(), any(), any())).thenReturn(true);
        when(repository.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailClipRepository.Work(7L, spec, key, java.time.LocalDate.of(2026, 11, 29), null));
        when(storage.metadata(key)).thenReturn(new StoredObject(key, 3L, "video/mp4", "etag", "STANDARD"));
        when(storage.resource(key)).thenAnswer(invocation -> {
            when(clock.instant()).thenReturn(start.plusSeconds(121));
            return new ByteArrayResource(new byte[]{1, 2, 3});
        });
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, clock, directory);

        assertThatThrownBy(() -> worker.process(7L)).isInstanceOf(java.io.IOException.class)
            .hasMessageContaining("download timed out");
        verifyNoInteractions(clips, processor);
        try (var files = Files.list(directory)) { assertThat(files).isEmpty(); }
    }

    @Test
    void unclaimedWorkDoesNotAccessStorage() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var storage = mock(ObjectStorageService.class);
        var clips = mock(VideoTailClipStorage.class);
        var processor = mock(VideoTailClipProcessor.class);
        var worker = new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), directory);
        assertThat(worker.process(7L)).isNull();
        verifyNoInteractions(storage, clips, processor);
    }
}

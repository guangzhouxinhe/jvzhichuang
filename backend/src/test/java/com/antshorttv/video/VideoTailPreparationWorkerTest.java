package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.storage.StoredObject;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;

class VideoTailPreparationWorkerTest {
    @TempDir Path directory;

    @Test
    void freezesProbedDurationInsteadOfEstimatedResultDuration() throws Exception {
        var preparations = mock(VideoTailPreparationRepository.class);
        var clips = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var storage = mock(ObjectStorageService.class);
        var processor = mock(VideoTailClipProcessor.class);
        when(preparations.claim(eq(7L), anyString(), any())).thenReturn(true);
        when(preparations.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailPreparationRepository.Work(7L, 1L, 2L, 3L, 4L, false, 9L));
        String key = "materials/1/2/videos/source.mp4";
        when(sources.require(1L, 2L, 3L, 4L)).thenReturn(new VideoContinuationSourceService.Source(
            4L, 5L, 1, key, new BigDecimal("5"), true));
        when(storage.metadata(key)).thenReturn(new StoredObject(key, 3L, "video/mp4", "etag", "STANDARD"));
        when(storage.resource(key)).thenReturn(new ByteArrayResource(new byte[]{1, 2, 3}));
        when(processor.probe(any())).thenReturn(new VideoTailClipProcessor.MediaInfo(
            new BigDecimal("5.123456"), 640, 480, "25/1", false));
        when(clips.prepare(any(), eq(key), eq(9L), any())).thenReturn(42L);
        when(preparations.bind(eq(7L), anyString(), eq(42L), any())).thenReturn(true);

        assertThat(new VideoTailPreparationWorker(preparations, clips, sources, storage, processor,
            Clock.systemUTC(), directory).process(7L)).isEqualTo(42L);
        var spec = org.mockito.ArgumentCaptor.forClass(VideoTailClipSpec.class);
        verify(clips).prepare(spec.capture(), eq(key), eq(9L), any());
        assertThat(spec.getValue().startSeconds()).isEqualByComparingTo("3.123456");
        assertThat(spec.getValue().endSeconds()).isEqualByComparingTo("5.123456");
        assertThat(spec.getValue().sourceFingerprint()).isEqualTo("etag");
        try (var files = Files.list(directory)) { assertThat(files).isEmpty(); }
    }

    @Test
    void preservesSourceFailureWhenFailureCheckpointCannotBeWritten() throws Exception {
        var preparations = mock(VideoTailPreparationRepository.class);
        var original = new IllegalStateException("Source unavailable");
        var checkpoint = new IllegalStateException("Database unavailable");
        when(preparations.claim(eq(7L), anyString(), any())).thenReturn(true);
        when(preparations.owned(eq(7L), anyString(), any())).thenThrow(original);
        doThrow(checkpoint).when(preparations).fail(eq(7L), anyString(), any());
        var worker = new VideoTailPreparationWorker(preparations, mock(VideoTailClipRepository.class),
            mock(VideoContinuationSourceService.class), mock(ObjectStorageService.class),
            mock(VideoTailClipProcessor.class), Clock.systemUTC(), directory);

        assertThatThrownBy(() -> worker.process(7L)).isSameAs(original)
            .satisfies(error -> assertThat(error.getSuppressed()).containsExactly(checkpoint));
    }

    @Test
    void slowDownloadStopsBeforeProbingAndRemovesTemporaryFile() throws Exception {
        var preparations = mock(VideoTailPreparationRepository.class);
        var clips = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var storage = mock(ObjectStorageService.class);
        var processor = mock(VideoTailClipProcessor.class);
        var clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(java.time.ZoneOffset.UTC);
        var start = java.time.Instant.parse("2026-11-29T01:00:00Z");
        when(clock.instant()).thenReturn(start);
        when(preparations.claim(eq(7L), anyString(), any())).thenReturn(true);
        when(preparations.owned(eq(7L), anyString(), any())).thenReturn(
            new VideoTailPreparationRepository.Work(7L, 1L, 2L, 3L, 4L, false, 9L));
        String key = "materials/1/2/videos/source.mp4";
        when(sources.require(1L, 2L, 3L, 4L)).thenReturn(new VideoContinuationSourceService.Source(
            4L, 5L, 1, key, BigDecimal.TEN, true));
        when(storage.metadata(key)).thenReturn(new StoredObject(key, 3L, "video/mp4", "etag", "STANDARD"));
        when(storage.resource(key)).thenAnswer(invocation -> {
            when(clock.instant()).thenReturn(start.plusSeconds(121));
            return new ByteArrayResource(new byte[]{1, 2, 3});
        });
        var worker = new VideoTailPreparationWorker(preparations, clips, sources, storage, processor, clock, directory);

        assertThatThrownBy(() -> worker.process(7L)).isInstanceOf(java.io.IOException.class)
            .hasMessageContaining("download timed out");
        verifyNoInteractions(clips, processor);
        try (var files = Files.list(directory)) { assertThat(files).isEmpty(); }
    }

    @Test
    void unclaimedRequestDoesNotReadSourceOrStorage() throws Exception {
        var preparations = mock(VideoTailPreparationRepository.class);
        var clips = mock(VideoTailClipRepository.class);
        var sources = mock(VideoContinuationSourceService.class);
        var storage = mock(ObjectStorageService.class);
        var processor = mock(VideoTailClipProcessor.class);
        assertThat(new VideoTailPreparationWorker(preparations, clips, sources, storage, processor,
            Clock.systemUTC(), directory).process(7L)).isNull();
        verifyNoInteractions(clips, sources, storage, processor);
    }
}

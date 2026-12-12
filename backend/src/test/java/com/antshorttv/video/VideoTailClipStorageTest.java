package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.storage.StoredObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VideoTailClipStorageTest {
    @TempDir Path directory;

    @Test
    void uploadsToVerifiedStagingAndReturnsOnlyCopiedObject() throws Exception {
        var storage = mock(ObjectStorageService.class);
        var service = new VideoTailClipStorage(storage, new ObjectStorageKeyFactory());
        Path file = Files.write(directory.resolve("clip.mp4"), new byte[] {1, 2, 3});
        String staging = "materials/1/2/uploads/202611/clip-7-v1/v1/original.mp4";
        String target = "materials/1/2/video-clips/202611/7/v1/original.mp4";
        var uploaded = new StoredObject(staging, 3, "video/mp4", "stage-etag", "STANDARD");
        var copied = new StoredObject(target, 3, "video/mp4", "final-etag", "STANDARD");
        when(storage.uploadOriginal(staging, file, "video/mp4", java.time.Duration.ofMinutes(2))).thenReturn(uploaded);
        when(storage.copyCompletedUploadOriginal(uploaded, target)).thenReturn(copied);

        assertThat(service.upload(1L, 2L, 7L, "v1", LocalDate.of(2026, 11, 29), file))
            .isEqualTo(copied);
        var order = inOrder(storage);
        order.verify(storage).uploadOriginal(staging, file, "video/mp4", java.time.Duration.ofMinutes(2));
        order.verify(storage).copyCompletedUploadOriginal(uploaded, target);
    }

    @Test
    void resumesCopyWithoutUploadingAgainAndRejectsCrossProjectSource() {
        var storage = mock(ObjectStorageService.class);
        var service = new VideoTailClipStorage(storage, new ObjectStorageKeyFactory());
        var staging = new StoredObject("materials/1/2/uploads/202611/clip-7-v1/v1/original.mp4",
            3, "video/mp4", "etag", "STANDARD");
        String target = "materials/1/2/video-clips/202611/7/v1/original.mp4";
        when(storage.copyCompletedUploadOriginal(staging, target)).thenThrow(new IllegalStateException("copy failed"));

        assertThatThrownBy(() -> service.promote(1L, 2L, 7L, "v1", LocalDate.of(2026, 11, 29), staging))
            .isInstanceOf(IllegalStateException.class).hasMessage("copy failed");
        assertThatThrownBy(() -> service.promote(1L, 9L, 7L, "v1", LocalDate.of(2026, 11, 29), staging))
            .isInstanceOf(IllegalArgumentException.class);
        verify(storage).copyCompletedUploadOriginal(staging, target);
        verifyNoMoreInteractions(storage);
    }
}

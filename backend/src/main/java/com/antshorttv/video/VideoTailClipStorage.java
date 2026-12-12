package com.antshorttv.video;

import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.storage.StoredObject;
import java.nio.file.Path;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

@Service
class VideoTailClipStorage {
    private final ObjectStorageService storage;
    private final ObjectStorageKeyFactory keys;

    VideoTailClipStorage(ObjectStorageService storage, ObjectStorageKeyFactory keys) {
        this.storage = storage;
        this.keys = keys;
    }

    StoredObject upload(Long tenantId, Long projectId, Long clipId, String version,
        LocalDate createdDate, Path file) {
        var staged = stage(tenantId, projectId, clipId, version, createdDate, file);
        return promote(tenantId, projectId, clipId, version, createdDate, staged);
    }

    StoredObject stage(Long tenantId, Long projectId, Long clipId, String version,
        LocalDate createdDate, Path file) {
        String staging = stagingKey(tenantId, projectId, clipId, version, createdDate);
        return storage.uploadOriginal(staging, file, "video/mp4", java.time.Duration.ofMinutes(2));
    }

    StoredObject promote(Long tenantId, Long projectId, Long clipId, String version,
        LocalDate createdDate, StoredObject staged) {
        String expected = stagingKey(tenantId, projectId, clipId, version, createdDate);
        if (staged == null || !expected.equals(staged.key()) || staged.size() <= 0
            || !"video/mp4".equals(staged.contentType()) || staged.eTag() == null || staged.eTag().isBlank()) {
            throw new IllegalArgumentException("Invalid staged tail clip");
        }
        String target = keys.projectOriginal(tenantId, projectId, "video-clips", clipId,
            version, createdDate, "mp4");
        return storage.copyCompletedUploadOriginal(staged, target);
    }

    private String stagingKey(Long tenantId, Long projectId, Long clipId, String version,
        LocalDate createdDate) {
        // Validate the final identity before writing a staging object.
        keys.projectOriginal(tenantId, projectId, "video-clips", clipId, version, createdDate, "mp4");
        return keys.verifiedUploadOriginal(tenantId, projectId, "clip-" + clipId + "-" + version,
            createdDate, "mp4");
    }
}

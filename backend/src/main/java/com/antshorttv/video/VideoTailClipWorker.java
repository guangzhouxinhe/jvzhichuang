package com.antshorttv.video;

import com.antshorttv.storage.ObjectStorageService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

final class VideoTailClipWorker {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VideoTailClipWorker.class);
    private final VideoTailClipRepository repository;
    private final ObjectStorageService storage;
    private final VideoTailClipStorage clips;
    private final VideoTailClipProcessor processor;
    private final Clock clock;
    private final Path temporaryRoot;

    VideoTailClipWorker(VideoTailClipRepository repository, ObjectStorageService storage,
        VideoTailClipStorage clips, VideoTailClipProcessor processor, Clock clock, Path temporaryRoot) {
        this.repository = repository;
        this.storage = storage;
        this.clips = clips;
        this.processor = processor;
        this.clock = clock;
        this.temporaryRoot = temporaryRoot;
    }

    Long process(long id) throws Exception {
        String token = UUID.randomUUID().toString();
        if (!repository.claim(id, token, now(), Duration.ofMinutes(10))) return null;
        Path directory = null;
        try {
            var work = repository.owned(id, token, now());
            if (work == null) return null;
            var spec = work.spec();
            var staged = work.staged();
            if (staged != null && !repository.renew(id, token, now(), Duration.ofMinutes(10))) return null;
            if (staged != null && storage.isObjectMissing(staged.key())) {
                if (!repository.resetMissingUpload(id, token, now())) return null;
                staged = null;
            }
            if (staged == null) {
                if (!work.sourceKey().startsWith("materials/" + spec.tenantId() + "/" + spec.projectId() + "/"))
                    throw new IOException("Source scope mismatch");
                var original = storage.metadata(work.sourceKey());
                if (!work.sourceKey().equals(original.key()) || original.size() <= 0
                    || original.size() > 1024L * 1024 * 1024
                    || !spec.sourceFingerprint().equals(original.eTag()))
                    throw new IOException("Source identity changed");
                Files.createDirectories(temporaryRoot);
                directory = Files.createTempDirectory(temporaryRoot, "tail-clip-");
                Path source = directory.resolve("source.mp4");
                // shortcut: response-header acquisition still relies on the COS client timeout.
                var downloadDeadline = clock.instant().plusSeconds(120);
                try (var input = storage.resource(work.sourceKey()).getInputStream();
                     var deadline = new VideoTailDownloadDeadline(input, Duration.between(clock.instant(), downloadDeadline));
                     var output = Files.newOutputStream(source)) {
                    byte[] buffer = new byte[65536];
                    long size = 0;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                        if (!clock.instant().isBefore(downloadDeadline)) throw new IOException("Source download timed out");
                        size += count;
                        if (size > original.size()) throw new IOException("Source size changed");
                        output.write(buffer, 0, count);
                    }
                    deadline.check();
                }
                if (!clock.instant().isBefore(downloadDeadline)) throw new IOException("Source download timed out");
                var afterDownload = storage.metadata(work.sourceKey());
                if (!original.eTag().equals(afterDownload.eTag()) || original.size() != afterDownload.size()
                    || Files.size(source) != original.size())
                    throw new IOException("Source identity changed during download");
                Path output = directory.resolve("tail.mp4");
                if (!repository.renew(id, token, now(), Duration.ofMinutes(10))) return null;
                var media = processor.cut(source, output, spec);
                var digest = MessageDigest.getInstance("SHA-256");
                try (var input = Files.newInputStream(output)) {
                    byte[] buffer = new byte[65536];
                    int count;
                    while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
                }
                if (!repository.renew(id, token, now(), Duration.ofMinutes(10))) return null;
                staged = clips.stage(spec.tenantId(), spec.projectId(), id, "v1", work.createdDate(), output);
                if (!repository.uploaded(id, token, staged, HexFormat.of().formatHex(digest.digest()), media, now())) return null;
            }
            if (!repository.renew(id, token, now(), Duration.ofMinutes(10))) return null;
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            var copied = clips.promote(spec.tenantId(), spec.projectId(), id, "v1", work.createdDate(), staged);
            return repository.complete(id, token, copied, now());
        } catch (Exception exception) {
            try {
                repository.fail(id, token, "Clip preparation failed: " + exception.getClass().getSimpleName(), now());
            } catch (Exception checkpointFailure) {
                if (checkpointFailure != exception) exception.addSuppressed(checkpointFailure);
            }
            throw exception;
        } finally {
            if (directory != null) {
                for (Path path : java.util.List.of(directory.resolve("tail.mp4"), directory.resolve("source.mp4"), directory)) {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException exception) {
                        log.warn("Tail clip {} temporary cleanup failed ({})", id, exception.getClass().getSimpleName());
                    }
                }
            }
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}

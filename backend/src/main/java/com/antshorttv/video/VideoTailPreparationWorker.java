package com.antshorttv.video;

import com.antshorttv.storage.ObjectStorageService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

final class VideoTailPreparationWorker {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VideoTailPreparationWorker.class);
    private final VideoTailPreparationRepository preparations;
    private final VideoTailClipRepository clips;
    private final VideoContinuationSourceService sources;
    private final ObjectStorageService storage;
    private final VideoTailClipProcessor processor;
    private final Clock clock;
    private final Path temporaryRoot;

    VideoTailPreparationWorker(VideoTailPreparationRepository preparations, VideoTailClipRepository clips,
        VideoContinuationSourceService sources, ObjectStorageService storage, VideoTailClipProcessor processor,
        Clock clock, Path temporaryRoot) {
        this.preparations = preparations;
        this.clips = clips;
        this.sources = sources;
        this.storage = storage;
        this.processor = processor;
        this.clock = clock;
        this.temporaryRoot = temporaryRoot;
    }

    Long process(long id) throws Exception {
        String token = UUID.randomUUID().toString();
        if (!preparations.claim(id, token, now())) return null;
        Path file = null;
        try {
            var work = preparations.owned(id, token, now());
            if (work == null) return null;
            var source = sources.require(work.tenantId(), work.projectId(), work.storyboardId(), work.sourceResultId());
            var metadata = storage.metadata(source.storageKey());
            if (!source.storageKey().equals(metadata.key()) || metadata.size() <= 0 || metadata.size() > 1024L * 1024 * 1024
                || metadata.eTag() == null || metadata.eTag().isBlank()) throw new IOException("Invalid source metadata");
            Files.createDirectories(temporaryRoot);
            file = Files.createTempFile(temporaryRoot, "tail-probe-", ".mp4");
            // shortcut: response-header acquisition still relies on the COS client timeout.
            var downloadDeadline = clock.instant().plusSeconds(120);
            try (var input = storage.resource(source.storageKey()).getInputStream();
                 var deadline = new VideoTailDownloadDeadline(input, java.time.Duration.between(clock.instant(), downloadDeadline));
                 var output = Files.newOutputStream(file)) {
                byte[] buffer = new byte[65536];
                long size = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (!clock.instant().isBefore(downloadDeadline)) throw new IOException("Source download timed out");
                    size += count;
                    if (size > metadata.size()) throw new IOException("Source size changed");
                    output.write(buffer, 0, count);
                }
                deadline.check();
            }
            if (!clock.instant().isBefore(downloadDeadline)) throw new IOException("Source download timed out");
            var after = storage.metadata(source.storageKey());
            if (Files.size(file) != metadata.size() || after.size() != metadata.size()
                || !metadata.eTag().equals(after.eTag())) throw new IOException("Source identity changed");
            if (preparations.owned(id, token, now()) == null) return null;
            var media = processor.probe(file);
            var spec = VideoTailClipSpec.of(work.tenantId(), work.projectId(), work.sourceResultId(),
                metadata.eTag(), media.durationSeconds(), work.keepAudio());
            if (preparations.owned(id, token, now()) == null) return null;
            long clipId = clips.prepare(spec, source.storageKey(), work.createdBy(), now());
            return preparations.bind(id, token, clipId, now()) ? clipId : null;
        } catch (Exception exception) {
            try {
                preparations.fail(id, token, now());
            } catch (Exception checkpointFailure) {
                if (checkpointFailure != exception) exception.addSuppressed(checkpointFailure);
            }
            throw exception;
        } finally {
            if (file != null) {
                try { Files.deleteIfExists(file); }
                catch (IOException exception) { log.warn("Preparation {} temporary cleanup failed", id); }
            }
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}

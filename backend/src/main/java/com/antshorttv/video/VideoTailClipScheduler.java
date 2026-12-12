package com.antshorttv.video;

import java.time.Clock;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

class VideoTailClipScheduler {
    private static final Logger log = LoggerFactory.getLogger(VideoTailClipScheduler.class);
    private final VideoTailClipRepository repository;
    private final VideoTailClipWorker worker;
    private final Clock clock;
    private final VideoTailPreparationRepository preparations;
    private final VideoTailPreparationWorker probe;

    VideoTailClipScheduler(VideoTailClipRepository repository, VideoTailClipWorker worker,
        VideoTailPreparationRepository preparations, VideoTailPreparationWorker probe, Clock clock) {
        this.repository = repository;
        this.worker = worker;
        this.clock = clock;
        this.preparations = preparations;
        this.probe = probe;
    }

    @Scheduled(fixedDelayString = "${ai.video-continuation.poll-delay-ms:5000}")
    public void tick() {
        for (Long id : preparations.available(LocalDateTime.now(clock))) {
            if (Thread.currentThread().isInterrupted()) return;
            try {
                probe.process(id);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                log.warn("Tail preparation {} failed ({})", id, exception.getClass().getSimpleName());
            }
        }
        for (Long id : repository.available(LocalDateTime.now(clock), 4)) {
            if (Thread.currentThread().isInterrupted()) return;
            try {
                worker.process(id);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                log.warn("Tail clip {} failed ({})", id, exception.getClass().getSimpleName());
            }
        }
    }
}

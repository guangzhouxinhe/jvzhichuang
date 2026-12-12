package com.antshorttv.video;

import com.antshorttv.storage.ObjectStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "ai.video-continuation.enabled", havingValue = "true")
class VideoTailClipConfiguration {
    @Bean
    VideoTailClipProcessor tailClipProcessor(ObjectMapper json,
        @Value("${ai.video-continuation.ffmpeg:ffmpeg}") String ffmpeg,
        @Value("${ai.video-continuation.ffprobe:ffprobe}") String ffprobe) {
        return new VideoTailClipProcessor(ffmpeg, ffprobe, Duration.ofSeconds(90), json);
    }

    @Bean
    VideoTailClipWorker tailClipWorker(VideoTailClipRepository repository, ObjectStorageService storage,
        VideoTailClipStorage clips, VideoTailClipProcessor processor,
        @Value("${ai.video-continuation.temp-directory:${java.io.tmpdir}/antv-tail-clips}") String tempDirectory) {
        return new VideoTailClipWorker(repository, storage, clips, processor, Clock.systemUTC(), Path.of(tempDirectory));
    }

    @Bean
    VideoTailPreparationWorker tailPreparationWorker(VideoTailPreparationRepository preparations,
        VideoTailClipRepository clips, VideoContinuationSourceService sources, ObjectStorageService storage,
        VideoTailClipProcessor processor,
        @Value("${ai.video-continuation.temp-directory:${java.io.tmpdir}/antv-tail-clips}") String tempDirectory) {
        return new VideoTailPreparationWorker(preparations, clips, sources, storage, processor,
            Clock.systemUTC(), Path.of(tempDirectory));
    }

    @Bean
    VideoTailClipScheduler tailClipScheduler(VideoTailClipRepository repository, VideoTailClipWorker worker,
        VideoTailPreparationRepository preparations, VideoTailPreparationWorker probe) {
        return new VideoTailClipScheduler(repository, worker, preparations, probe, Clock.systemUTC());
    }
}

package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class VideoTailClipConfigurationTest {
    @Test
    void disabledByDefaultWithoutCreatingStorageWorkers() {
        new ApplicationContextRunner().withUserConfiguration(VideoTailClipConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(VideoTailClipWorker.class);
            assertThat(context).doesNotHaveBean(VideoTailClipScheduler.class);
            assertThat(context).doesNotHaveBean(VideoTailClipProcessor.class);
        });
    }
}

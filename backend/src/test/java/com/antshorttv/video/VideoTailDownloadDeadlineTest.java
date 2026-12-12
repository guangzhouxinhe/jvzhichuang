package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class VideoTailDownloadDeadlineTest {
    @Test
    void closesBlockedReadAtDeadline() throws Exception {
        var closed = new CountDownLatch(1);
        InputStream input = new InputStream() {
            @Override public int read() throws IOException {
                try {
                    if (!closed.await(3, TimeUnit.SECONDS)) throw new IOException("Close did not unblock read");
                    return -1;
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException(exception);
                }
            }
            @Override public void close() { closed.countDown(); }
        };
        try (var deadline = new VideoTailDownloadDeadline(input, Duration.ofMillis(30))) {
            assertThat(input.read()).isEqualTo(-1);
            assertThatThrownBy(deadline::check).isInstanceOf(IOException.class).hasMessageContaining("timed out");
        }
    }

    @Test
    void normalCompletionCancelsWatchdogWithoutClosingCallerStream() throws Exception {
        var closed = new CountDownLatch(1);
        InputStream input = new java.io.ByteArrayInputStream(new byte[]{1}) {
            @Override public void close() { closed.countDown(); }
        };
        try (var deadline = new VideoTailDownloadDeadline(input, Duration.ofMillis(30))) {
            assertThat(input.read()).isEqualTo(1);
            deadline.check();
        }
        assertThat(closed.await(100, TimeUnit.MILLISECONDS)).isFalse();
    }
}

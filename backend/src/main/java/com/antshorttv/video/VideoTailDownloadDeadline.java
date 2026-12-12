package com.antshorttv.video;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Timer;
import java.util.TimerTask;

final class VideoTailDownloadDeadline implements AutoCloseable {
    private final Timer timer = new Timer("tail-download-deadline", true);
    private volatile boolean expired;

    VideoTailDownloadDeadline(InputStream input, Duration timeout) {
        timer.schedule(new TimerTask() {
            @Override public void run() {
                expired = true;
                try { input.close(); }
                catch (IOException ignored) { /* The reader reports the failed download. */ }
            }
        }, Math.max(0, timeout.toMillis()));
    }

    void check() throws IOException {
        if (expired) throw new IOException("Source download timed out");
    }

    @Override public void close() { timer.cancel(); }
}

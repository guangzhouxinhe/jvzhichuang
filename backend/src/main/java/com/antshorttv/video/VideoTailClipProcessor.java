package com.antshorttv.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class VideoTailClipProcessor {
    private static final long MAX_INPUT_BYTES = 1024L * 1024 * 1024;
    private static final long MAX_OUTPUT_BYTES = 100L * 1024 * 1024;
    private final String ffmpeg;
    private final String ffprobe;
    private final Duration timeout;
    private final ObjectMapper json;

    VideoTailClipProcessor(String ffmpeg, String ffprobe, Duration timeout, ObjectMapper json) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("Invalid clip process timeout");
        }
        this.ffmpeg = ffmpeg;
        this.ffprobe = ffprobe;
        this.timeout = timeout;
        this.json = json;
    }

    MediaInfo probe(Path input) throws IOException, InterruptedException {
        requireInput(input);
        byte[] result = run(List.of(ffprobe, "-v", "error", "-protocol_whitelist", "file",
            "-show_entries", "stream=codec_type,width,height,duration,avg_frame_rate:format=duration",
            "-of", "json", input.toAbsolutePath().toString()));
        var root = json.readTree(result);
        MediaInfo video = null;
        boolean audio = false;
        for (var stream : root.path("streams")) {
            if ("audio".equals(stream.path("codec_type").asText())) audio = true;
            if (video == null && "video".equals(stream.path("codec_type").asText())) {
                String duration = stream.path("duration").asText("");
                if (duration.isBlank() || "N/A".equals(duration)) duration = root.path("format").path("duration").asText();
                try {
                    video = new MediaInfo(new BigDecimal(duration), stream.path("width").asInt(),
                        stream.path("height").asInt(), stream.path("avg_frame_rate").asText(), false);
                } catch (NumberFormatException exception) {
                    throw new IOException("Video duration is unavailable", exception);
                }
            }
        }
        if (video == null || video.durationSeconds().signum() <= 0 || video.width() <= 0
            || video.height() <= 0 || (long) video.width() * video.height() > 33_177_600L) {
            throw new IOException("Invalid video stream");
        }
        return new MediaInfo(video.durationSeconds(), video.width(), video.height(), video.frameRate(), audio);
    }

    MediaInfo cut(Path input, Path output, VideoTailClipSpec spec) throws IOException, InterruptedException {
        MediaInfo source = probe(input);
        if (source.durationSeconds().compareTo(spec.endSeconds()) != 0) {
            throw new IOException("Source duration changed after clip preparation");
        }
        // Reserve the output atomically; a failed attempt must never delete an existing file.
        Files.createFile(output);
        boolean completed = false;
        try {
            List<String> command = new ArrayList<>(List.of(ffmpeg, "-v", "error", "-nostdin", "-y",
                "-protocol_whitelist", "file", "-threads", "1", "-i", input.toAbsolutePath().toString(),
                "-ss", spec.startSeconds().toPlainString(), "-t", "2", "-map", "0:v:0",
                "-map_metadata", "-1", "-map_chapters", "-1", "-c:v", "libx264", "-threads", "1",
                "-filter_threads", "1", "-pix_fmt", "yuv420p", "-preset", "fast", "-crf", "18"));
            if (spec.keepAudio() && source.hasAudio()) {
                command.addAll(List.of("-map", "0:a:0", "-c:a", "aac", "-ar", "48000", "-ac", "2"));
            } else command.add("-an");
            command.addAll(List.of("-movflags", "+faststart", "-fs", Long.toString(MAX_OUTPUT_BYTES),
                "-f", "mp4", output.toAbsolutePath().toString()));
            run(command);
            MediaInfo actual = probe(output);
            if (Files.size(output) >= MAX_OUTPUT_BYTES
                || actual.durationSeconds().compareTo(new BigDecimal("2")) < 0
                || actual.durationSeconds().compareTo(new BigDecimal("2.05")) > 0
                || actual.width() != source.width() || actual.height() != source.height()
                || actual.hasAudio() != (spec.keepAudio() && source.hasAudio())) {
                throw new IOException("Tail clip failed output validation");
            }
            run(List.of(ffmpeg, "-v", "error", "-xerror", "-nostdin", "-protocol_whitelist", "file",
                "-threads", "1", "-i", output.toAbsolutePath().toString(), "-f", "null", "-"));
            completed = true;
            return actual;
        } finally {
            if (!completed) Files.deleteIfExists(output);
        }
    }

    private void requireInput(Path input) throws IOException {
        if (!Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS)
            || Files.size(input) <= 0 || Files.size(input) > MAX_INPUT_BYTES) {
            throw new IOException("Invalid local video file or file size");
        }
    }

    private byte[] run(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (var input = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    int keep = Math.min(count, 65_536 - captured.size());
                    if (keep > 0) captured.write(buffer, 0, keep);
                }
            } catch (IOException ignored) {
                // The process may be terminated on timeout or interruption.
            }
        }, "tail-clip-output");
        reader.setDaemon(true);
        reader.start();
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IOException("Video processing timed out");
            }
            reader.join(1000);
            if (reader.isAlive() || process.exitValue() != 0) {
                throw new IOException("Video processing failed");
            }
            return captured.toByteArray();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw exception;
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }

    record MediaInfo(BigDecimal durationSeconds, int width, int height, String frameRate, boolean hasAudio) {}
}

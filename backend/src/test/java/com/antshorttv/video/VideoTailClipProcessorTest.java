package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VideoTailClipProcessorTest {
    @TempDir Path directory;
    private final String ffmpeg = System.getProperty("test.ffmpeg", "ffmpeg");
    private final String ffprobe = System.getProperty("test.ffprobe", "ffprobe");

    @Test
    void cutsTheBlueTailRatherThanTheRedBeginningAndMutesAudio() throws Exception {
        Path input = fixture("source.mp4", "4");
        Path output = directory.resolve("tail.mp4");
        var processor = new VideoTailClipProcessor(ffmpeg, ffprobe, Duration.ofSeconds(30), new ObjectMapper());
        var source = processor.probe(input);
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "fixture", source.durationSeconds(), false);

        var result = processor.cut(input, output, spec);

        assertThat(result.durationSeconds()).isBetween(new java.math.BigDecimal("2"), new java.math.BigDecimal("2.05"));
        assertThat(result.width()).isEqualTo(160);
        assertThat(result.height()).isEqualTo(90);
        assertThat(result.hasAudio()).isFalse();
        Path pixel = directory.resolve("pixel.rgb");
        run(List.of(ffmpeg, "-v", "error", "-i", output.toString(), "-frames:v", "1",
            "-vf", "scale=1:1", "-pix_fmt", "rgb24", "-f", "rawvideo", pixel.toString()));
        byte[] rgb = Files.readAllBytes(pixel);
        assertThat(Byte.toUnsignedInt(rgb[2])).isGreaterThan(200);
        assertThat(Byte.toUnsignedInt(rgb[0])).isLessThan(40);
    }

    @Test
    void preservesAudioOnlyWhenRequestedAndNeverOverwritesAnOutput() throws Exception {
        Path input = fixture("audio.mp4", "4");
        Path output = directory.resolve("with-audio.mp4");
        var processor = new VideoTailClipProcessor(ffmpeg, ffprobe, Duration.ofSeconds(30), new ObjectMapper());
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "fixture", processor.probe(input).durationSeconds(), true);
        assertThat(processor.cut(input, output, spec).hasAudio()).isTrue();
        byte[] original = Files.readAllBytes(output);
        assertThatThrownBy(() -> processor.cut(input, output, spec)).isInstanceOf(Exception.class);
        assertThat(Files.readAllBytes(output)).isEqualTo(original);
    }

    @Test
    void rejectsCorruptSources() throws Exception {
        var processor = new VideoTailClipProcessor(ffmpeg, ffprobe, Duration.ofSeconds(30), new ObjectMapper());
        Path input = Files.writeString(directory.resolve("bad.mp4"), "not video");
        assertThatThrownBy(() -> processor.probe(input)).isInstanceOf(Exception.class);
    }

    @Test
    void refusesAStaleRangeBeforeCreatingOutput() throws Exception {
        Path input = fixture("changed.mp4", "4");
        Path output = directory.resolve("stale.mp4");
        var processor = new VideoTailClipProcessor(ffmpeg, ffprobe, Duration.ofSeconds(30), new ObjectMapper());
        var spec = VideoTailClipSpec.of(1L, 2L, 3L, "fixture", new java.math.BigDecimal("5"), false);
        assertThatThrownBy(() -> processor.cut(input, output, spec))
            .isInstanceOf(java.io.IOException.class).hasMessageContaining("duration changed");
        assertThat(output).doesNotExist();
    }

    @Test
    void boundsProbeExecutionTime() throws Exception {
        Path input = fixture("timeout.mp4", "4");
        var processor = new VideoTailClipProcessor(ffmpeg, ffprobe, Duration.ofNanos(1), new ObjectMapper());
        assertThatThrownBy(() -> processor.probe(input))
            .isInstanceOf(java.io.IOException.class).hasMessageContaining("timed out");
    }

    private Path fixture(String name, String duration) throws Exception {
        Path input = directory.resolve(name);
        run(List.of(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "color=c=red:s=160x90:r=24:d=2",
            "-f", "lavfi", "-i", "color=c=blue:s=160x90:r=24:d=2", "-f", "lavfi", "-i",
            "sine=frequency=440:duration=4", "-filter_complex", "[0:v][1:v]concat=n=2:v=1:a=0[v]",
            "-map", "[v]", "-map", "2:a", "-t", duration, "-c:v", "libx264", "-pix_fmt", "yuv420p",
            "-c:a", "aac", input.toString()));
        return input;
    }

    private void run(List<String> command) throws Exception {
        Path log = Files.createTempFile(directory, "ffmpeg-test-", ".log");
        Process process = new ProcessBuilder(new ArrayList<>(command)).redirectErrorStream(true)
            .redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).withFailMessage(Files.readString(log)).isZero();
        } finally {
            process.destroyForcibly();
        }
    }
}

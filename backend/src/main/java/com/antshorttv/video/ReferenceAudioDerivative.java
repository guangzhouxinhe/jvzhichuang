package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.storage.ObjectStorageService;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class ReferenceAudioDerivative {
    private static final int RATE = ReferenceAudioPlan.SAMPLE_RATE;
    private static final int DECODE_SECONDS = ReferenceAudioPlan.DECODE_SECONDS;
    private final ObjectStorageService storage;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final String ffmpeg;

    ReferenceAudioDerivative(ObjectStorageService storage, JdbcTemplate jdbc,
        TransactionTemplate transactions, @Value("${ai.reference-audio.ffmpeg:${ai.video-continuation.ffmpeg:ffmpeg}}") String ffmpeg) {
        this.storage = storage;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.ffmpeg = ffmpeg;
    }

    String prepare(long tenantId, String source, int millis, boolean pad) {
        if (tenantId <= 0 || !source.startsWith("materials/") || millis < 1500 || millis > DECODE_SECONDS * 1000) {
            throw invalid("参考音频的处理参数不受支持，请更换素材。");
        }
        var object = storage.metadata(source);
        if (object.size() <= 0 || object.size() > ReferenceAudioPlan.MAX_INPUT_BYTES || object.eTag() == null || object.eTag().isBlank()) {
            throw invalid("无法确认参考音频的文件版本或大小，请重新上传。");
        }
        String identity = digest("wav16k-mono-v1\n" + tenantId + "\n" + source + "\n" + object.eTag()
            + "\n" + object.size() + "\n" + millis + "\n" + pad);
        String key = "materials/%d/reference-audio/%s.wav".formatted(tenantId, identity);
        long expected = ReferenceAudioPlan.wavSize(millis);
        return transactions.execute(status -> {
            // The cache row serializes each immutable source version and target across instances.
            jdbc.update("insert into reference_audio_derivative(cache_key) values (?) on duplicate key update cache_key=values(cache_key)", identity);
            Long size = jdbc.queryForObject("select file_size from reference_audio_derivative where cache_key=? for update",
                Long.class, identity);
            if (size == null || size != expected || storage.isObjectMissing(key)) {
                byte[] wav = render(source, object.size(), millis, pad);
                storage.uploadOriginal(key, wav, "audio/wav");
                jdbc.update("update reference_audio_derivative set file_size=? where cache_key=?", expected, identity);
            }
            return key;
        });
    }

    private byte[] render(String source, long sourceSize, int millis, boolean pad) {
        Path input = null;
        Path output = null;
        try {
            input = Files.createTempFile("antv-reference-", ".input");
            output = Files.createTempFile("antv-reference-", ".pcm");
            try (var stream = storage.resource(source).getInputStream(); var destination = Files.newOutputStream(input)) {
                long remaining = sourceSize;
                while (remaining > 0) {
                    byte[] chunk = stream.readNBytes((int) Math.min(64 * 1024, remaining));
                    if (chunk.length == 0) throw new IOException("Incomplete audio source");
                    destination.write(chunk);
                    remaining -= chunk.length;
                }
                if (stream.read() != -1) throw new IOException("Source size changed");
            }
            String demuxer = audioDemuxer(input);
            Process process = new ProcessBuilder(ffmpeg, "-v", "error", "-xerror", "-nostdin", "-y",
                "-protocol_whitelist", "file", "-threads", "1", "-f", demuxer, "-i", input.toString(), "-map", "0:a:0",
                "-t", Integer.toString(DECODE_SECONDS), "-ac", "1", "-ar", Integer.toString(RATE),
                "-c:a", "pcm_s16le", "-f", "s16le", output.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(45, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IOException("Audio decode failed");
                }
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
            long decoded = Files.size(output);
            if (decoded < RATE * 3L || decoded > RATE * 2L * DECODE_SECONDS || decoded % 2 != 0) {
                throw invalid("参考音频解码后不足 1.5 秒或文件异常，请更换音频。");
            }
            byte[] pcm = Files.readAllBytes(output);
            int samples = RATE * millis / 1000;
            int first = audibleSegment(pcm, samples);
            if (first < 0) throw invalid("参考音频没有足够的有效声音，请更换音频。");
            int start = pad ? 0 : first;
            int available = pcm.length / 2 - start;
            if (!pad && available < samples) throw invalid("参考音频实际时长与登记时长不符，请重新上传。");
            return wav(pcm, start, samples, Math.min(available, samples));
        } catch (IOException exception) {
            throw invalid("参考音频读取或转码失败，请重试或更换音频。");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw invalid("参考音频准备中断，请重试。");
        } finally {
            remove(input);
            remove(output);
        }
    }

    private static String audioDemuxer(Path input) throws IOException {
        try (var stream = Files.newInputStream(input)) {
            byte[] header = stream.readNBytes(12);
            if (header.length == 12 && "RIFF".equals(new String(header, 0, 4, StandardCharsets.US_ASCII))
                && "WAVE".equals(new String(header, 8, 4, StandardCharsets.US_ASCII))) return "wav";
            if (header.length >= 3 && ("ID3".equals(new String(header, 0, 3, StandardCharsets.US_ASCII))
                || (header[0] == (byte) 0xff && (header[1] & 0xe0) == 0xe0))) return "mp3";
            throw invalid("参考音频文件格式不受支持，请上传 MP3 或 WAV。");
        }
    }

    // Choose the fixed-length window with most active 20 ms frames, keeping the earliest tie.
    private static int audibleSegment(byte[] pcm, int samples) {
        var data = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int frameSamples = RATE / 50;
        int frames = (pcm.length / 2 + frameSamples - 1) / frameSamples;
        int[] activity = new int[frames + 1];
        for (int frame = 0; frame < frames; frame++) {
            long energy = 0;
            int count = Math.min(frameSamples, data.remaining() / 2);
            for (int i = 0; i < count; i++) {
                long sample = data.getShort();
                energy += sample * sample;
            }
            activity[frame + 1] = activity[frame] + (energy >= 128L * 128L * count ? 1 : 0);
        }
        int span = Math.min(frames, (samples + frameSamples - 1) / frameSamples);
        int best = 0;
        int start = 0;
        for (int frame = 0; frame + span <= frames; frame++) {
            int active = activity[frame + span] - activity[frame];
            if (active > best) {
                best = active;
                start = frame * frameSamples;
            }
        }
        if (best < 10) return -1;
        return Math.min(start, Math.max(0, pcm.length / 2 - samples));
    }

    private static byte[] wav(byte[] pcm, int start, int samples, int available) {
        int size = samples * 2;
        var wave = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
        wave.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + size);
        wave.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
            .putShort((short) 1).putInt(RATE).putInt(2 * RATE).putShort((short) 2).putShort((short) 16);
        wave.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(size).put(pcm, 2 * start, 2 * available);
        return wave.array();
    }

    private static void remove(Path path) {
        if (path == null) return;
        try { Files.deleteIfExists(path); } catch (IOException ignored) { }
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static BusinessException invalid(String message) { return new BusinessException(ErrorCode.VALIDATION_ERROR, message); }
}

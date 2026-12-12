package com.antshorttv.downloadcenter;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class JianyingDraft {
    static final String KIND = "JIANYING_DRAFT";
    private static final String PATH = "##_draftpath_placeholder_0E685133-18CE-45ED-8CB8-2904A212EC80_##";
    private static final long MAX_VIDEO_BYTES = 1024L * 1024 * 1024;
    private static final long MAX_MEDIA_BYTES = 4 * MAX_VIDEO_BYTES;

    record Clip(int shotNo, DownloadTask.Source source) {}
    record Snapshot(String root, String projectName, long episodeNo, List<Clip> clips) {
        String fileName() { return root + ".zip"; }
    }

    static void write(ZipOutputStream zip, Path archive, String root, List<DownloadSourceResolver.File> files,
        ObjectMapper json, String ffprobe, Runnable heartbeat) throws IOException {
        ObjectNode template;
        try (var input = JianyingDraft.class.getResourceAsStream("/jianying/draft-template.json")) {
            template = (ObjectNode) json.readTree(input);
        }
        var content = (ObjectNode) template.get("content");
        var meta = (ObjectNode) template.get("meta");
        var canvas = (ObjectNode) content.get("canvas_config");
        var track = (ObjectNode) content.get("tracks").get(0);
        var segments = track.withArray("segments");
        var materials = (ObjectNode) content.get("materials");
        var videos = materials.withArray("videos");
        var speeds = materials.withArray("speeds");
        var metaVideos = ((ObjectNode) meta.get("draft_materials").get(0)).withArray("value");
        String draftId = id();
        long millis = Instant.now().toEpochMilli(), micros = millis * 1000;
        content.put("id", draftId).put("create_time", micros).put("update_time", micros);
        track.put("id", id());
        meta.put("draft_id", draftId).put("draft_root_path", PATH).put("draft_fold_path", PATH + "/" + root)
            .put("draft_name", root).put("tm_draft_create_time", micros).put("tm_draft_modified_time", micros);

        Path video = archive.resolveSibling(archive.getFileName() + ".mp4");
        Path report = archive.resolveSibling(archive.getFileName() + ".json");
        long start = 0, totalBytes = 0;
        zip.setLevel(Deflater.NO_COMPRESSION);
        try {
            for (var file : files) {
                heartbeat.run();
                Media media;
                try {
                    try (var input = file.content().open(); var output = Files.newOutputStream(video)) {
                        long size = 0, nextHeartbeat = System.nanoTime() + 30_000_000_000L;
                        byte[] buffer = new byte[64 * 1024];
                        for (int count; (count = input.read(buffer)) != -1;) {
                            if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
                            size += count;
                            if (size > MAX_VIDEO_BYTES || totalBytes + size > MAX_MEDIA_BYTES)
                                throw invalid(file.name() + "：剪映导出素材超出大小限制。");
                            output.write(buffer, 0, count);
                            if (System.nanoTime() >= nextHeartbeat) {
                                heartbeat.run();
                                nextHeartbeat = System.nanoTime() + 30_000_000_000L;
                            }
                        }
                        totalBytes += size;
                    }
                    media = probe(ffprobe, video, report, json);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted", ex);
                } catch (IOException | IllegalArgumentException | ArithmeticException ex) {
                    throw invalid(file.name() + "：无法读取视频素材或媒体信息。");
                }
                String relative = "materials/video/" + file.name();
                String materialId = id(), speedId = id();
                String path = PATH + "/" + relative;
                if (start == 0) canvas.put("width", media.width()).put("height", media.height());
                fillVideo(videos.addObject().put("id", materialId).put("path", path).put("material_name", file.name())
                    .put("type", "video").put("category", "video").put("create_time", micros), media);
                fillVideo(metaVideos.addObject().put("id", materialId).put("file_Path", path).put("material_name", file.name())
                    .put("import_time", micros).put("import_time_ms", millis).put("item_source", 1).put("md5", "")
                    .put("codec", media.codec()).put("bit_rate", media.bitRate()), media);
                speeds.addObject().put("id", speedId).put("mode", 0).put("speed", 1.0).put("type", "speed").putNull("curve_speed");
                ObjectNode segment = template.get("segment").deepCopy();
                segment.put("id", id()).put("material_id", materialId).putArray("extra_material_refs").add(speedId);
                segment.putObject("source_timerange").put("start", 0).put("duration", media.duration());
                segment.putObject("target_timerange").put("start", start).put("duration", media.duration());
                segments.add(segment);
                start = Math.addExact(start, media.duration());
                zip.putNextEntry(new ZipEntry(root + "/" + relative));
                Files.copy(video, zip);
                zip.closeEntry();
            }
        } finally {
            Files.deleteIfExists(video);
            Files.deleteIfExists(report);
        }
        content.put("duration", start);
        heartbeat.run();
        byte[] timeline = json.writeValueAsBytes(content);
        entry(zip, root + "/draft_info.json", timeline);
        entry(zip, root + "/draft_content.json", timeline);
        entry(zip, root + "/draft_meta_info.json", json.writeValueAsBytes(meta));
    }

    private static void fillVideo(ObjectNode node, Media media) {
        node.put("metetype", "video").put("duration", media.duration()).put("width", media.width())
            .put("height", media.height()).put("fps", media.frameRate() / 1000.0).put("frame_rate", media.frameRate());
    }

    private record Media(long duration, int width, int height, int frameRate, long bitRate, String codec) {}

    private static Media probe(String ffprobe, Path video, Path report, ObjectMapper json) throws IOException, InterruptedException {
        var process = new ProcessBuilder(ffprobe, "-v", "error", "-protocol_whitelist", "file", "-f", "mov",
            "-enable_drefs", "0", "-select_streams", "V:0", "-show_entries",
            "stream=width,height,duration,avg_frame_rate,r_frame_rate,codec_name,bit_rate:format=duration", "-of", "json",
            video.toAbsolutePath().toString())
            .redirectOutput(report.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0 || Files.size(report) > 65536)
                throw new IOException("ffprobe failed");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        var info = json.readTree(report.toFile());
        var stream = info.path("streams").path(0);
        String duration = stream.path("duration").asText("");
        if (duration.isBlank() || "N/A".equals(duration)) duration = info.path("format").path("duration").asText();
        long micros = new BigDecimal(duration).movePointRight(6).setScale(0, RoundingMode.HALF_UP).longValueExact();
        int width = stream.path("width").asInt(), height = stream.path("height").asInt();
        String rate = stream.path("avg_frame_rate").asText("0/0");
        if ("0/0".equals(rate)) rate = stream.path("r_frame_rate").asText();
        String[] parts = rate.split("/", -1);
        if (parts.length != 2) throw new IOException("Missing video frame rate");
        int fps = new BigDecimal(parts[0]).movePointRight(3).divide(new BigDecimal(parts[1]), 0, RoundingMode.HALF_UP).intValueExact();
        if (micros <= 0 || width <= 0 || height <= 0 || fps <= 0) throw new IOException("Invalid video metadata");
        String codec = switch (stream.path("codec_name").asText()) {
            case "h264" -> "AVC";
            case "hevc" -> "HEVC";
            default -> stream.path("codec_name").asText();
        };
        return new Media(micros, width, height, fps, stream.path("bit_rate").asLong(), codec);
    }

    private static void entry(ZipOutputStream zip, String path, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static String id() { return UUID.randomUUID().toString().replace("-", ""); }

    private static BusinessException invalid(String message) { return new BusinessException(ErrorCode.VALIDATION_ERROR, message); }
}

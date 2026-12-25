package com.antshorttv.video;

import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiImageRequest;
import com.antshorttv.ai.AiImageResponse;
import com.antshorttv.ai.AiModelEntity;
import com.antshorttv.ai.AiProviderAdapter;
import com.antshorttv.ai.AiProviderConfigEntity;
import com.antshorttv.ai.AiProviderEntity;
import com.antshorttv.ai.AiProviderExecutionOutcome;
import com.antshorttv.ai.AiProviderReconciliationStatus;
import com.antshorttv.ai.AiTextRequest;
import com.antshorttv.ai.AiTextResponse;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class GptProtoVideoProviderAdapter extends AiProviderAdapter {
    public static final String CODE = "GPTPROTO";
    public static final String FAST = "dreamina-seedance-2-0-fast-260128";
    public static final String STANDARD = "dreamina-seedance-2-0-260128";
    public static final String MINI = "dreamina-seedance-2-0-mini-260615";
    public static final String SEEDANCE_25 = "dreamina-seedance-2-5-260628";
    public static final String HAPPY = "happywan-prime";
    public static final Duration POLL_INTERVAL = Duration.ofSeconds(15);
    private static final Set<String> RATIOS = Set.of("16:9", "9:16", "4:3", "3:4", "1:1", "21:9", "adaptive");
    private final ObjectMapper json;
    private final URI base;
    private final String key;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
        .version(HttpClient.Version.HTTP_1_1).build();

    @Autowired
    public GptProtoVideoProviderAdapter(ObjectMapper json) {
        this(json, URI.create("https://gptproto.com/api/v3/"), System.getenv("GPTPROTO_API_KEY"));
    }

    GptProtoVideoProviderAdapter(ObjectMapper json, URI base, String key) {
        this.json = json;
        this.base = base;
        this.key = key == null ? "" : key.strip();
    }

    @Override public String providerCode() { return CODE; }

    public boolean configured() { return !key.isBlank(); }

    @Override
    public AiTextResponse text(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiTextRequest request) {
        throw new UnsupportedOperationException("GPTProto only supports video generation here.");
    }

    @Override
    public AiImageResponse image(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiImageRequest request) {
        throw new UnsupportedOperationException("GPTProto only supports video generation here.");
    }

    public static int editSeconds(java.math.BigDecimal duration) {
        if (duration==null || duration.compareTo(java.math.BigDecimal.valueOf(4))<0
            || duration.compareTo(java.math.BigDecimal.valueOf(30))>0)
            throw new AiGatewayException(ErrorCode.VALIDATION_ERROR,"视频编辑需要 4 至 30 秒的原视频，请更换素材。");
        return duration.setScale(0,java.math.RoundingMode.CEILING).intValueExact();
    }

    public void validate(String model, int seconds, String resolution, String ratio, boolean watermark) {
        boolean durationSupported = model != null && switch (model) {
            case STANDARD, FAST, MINI -> seconds >= 4 && seconds <= 15;
            case SEEDANCE_25 -> seconds >= 4 && seconds <= 30;
            case HAPPY -> seconds >= 2 && seconds <= 45;
            default -> false;
        };
        if (!durationSupported
            || !("480p".equalsIgnoreCase(resolution) || "720p".equalsIgnoreCase(resolution)
                    || ((HAPPY.equals(model) || STANDARD.equals(model) || SEEDANCE_25.equals(model))
                        && "1080p".equalsIgnoreCase(resolution))
                    || (STANDARD.equals(model) && "4k".equalsIgnoreCase(resolution)))
            || ratio == null || !RATIOS.contains(ratio) || (!HAPPY.equals(model) && !SEEDANCE_25.equals(model) && "adaptive".equals(ratio))
            || (watermark && !HAPPY.equals(model))) {
            throw new AiGatewayException(ErrorCode.VALIDATION_ERROR, "所选 GPTProto 模型不支持此时长、分辨率、比例或水印设置。");
        }
    }

    public AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> submit(AiModelEntity model, AiVideoTaskEntity task)
        throws IOException, InterruptedException {
        String code = model.getModelCode();
        int seconds = task.durationSeconds == null ? 5 : task.durationSeconds;
        validate(code, seconds, task.resolution, task.aspectRatio, Boolean.TRUE.equals(task.watermark));
        String prompt = task.compiledPrompt == null || task.compiledPrompt.isBlank() ? task.prompt : task.compiledPrompt;
        var payload = json.createObjectNode().put("prompt", prompt).put("duration", seconds)
            .put("generate_audio", !Boolean.FALSE.equals(task.generateAudio))
            .put("is_upload_oss", true);
        String vendor;
        if (HAPPY.equals(code)) {
            vendor = "alibaba";
            payload.put("ratio", task.aspectRatio).put("resolution", task.resolution.toUpperCase(Locale.ROOT))
                .put("watermark", Boolean.TRUE.equals(task.watermark)).put("return_last_frame", false).put("output_format", "mp4");
        } else {
            vendor = "doubao";
            payload.put("aspect_ratio", task.aspectRatio).put("resolution", task.resolution.toLowerCase(Locale.ROOT))
                .put("seed", task.randomSeed == null ? -1 : task.randomSeed);
            if (MINI.equals(code)) payload.put("camera_fixed", false);
        }
        String scene = addMedia(code, task, payload);
        if (SEEDANCE_25.equals(code) && "adaptive".equals(task.aspectRatio)) {
            if (payload.path("videos").size()!=1)
                throw new AiGatewayException(ErrorCode.VALIDATION_ERROR,"视频编辑需要一个原视频。");
            // Only the provider receives -1. Local estimates use the verified source duration.
            payload.put("duration",-1);
        }
        JsonNode data = send(request(vendor + "/" + code + "/" + scene)
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build());
        String id = checkedId(data.path("id").asText(""));
        return pending(id);
    }

    private String addMedia(String code, AiVideoTaskEntity task, ObjectNode payload) throws IOException {
        JsonNode snapshot = task.requestSnapshotJson == null ? json.createObjectNode() : json.readTree(task.requestSnapshotJson);
        var images = json.createArrayNode();
        var videos = json.createArrayNode();
        var audios = json.createArrayNode();
        for (JsonNode item : snapshot.path("references")) {
            String url = mediaUrl(item.path("providerUrl").asText(""));
            switch (item.path("reference").path("mediaType").asText()) {
                case "IMAGE" -> images.add(url);
                case "VIDEO" -> videos.add(url);
                case "AUDIO" -> audios.add(url);
                default -> throw new AiGatewayException(ErrorCode.VALIDATION_ERROR, "无法识别参考素材类型。");
            }
        }
        boolean happy = HAPPY.equals(code);
        boolean last = task.lastFrameUrl != null && !task.lastFrameUrl.isBlank();
        if (images.isEmpty() && videos.isEmpty() && audios.isEmpty()) {
            if (task.firstFrameUrl != null && !task.firstFrameUrl.isBlank()) images.add(mediaUrl(task.firstFrameUrl));
            else if (!last) return "text-to-video";
        }
        if ((STANDARD.equals(code) || FAST.equals(code) || MINI.equals(code)) && !images.isEmpty()) {
            payload.put("is_upload_media", true);
        }
        if (images.size() == 1 && videos.isEmpty() && audios.isEmpty()) {
            payload.put(happy && last ? "first_image" : "image", images.get(0).asText());
            if (last) payload.put("last_image", mediaUrl(task.lastFrameUrl));
            if (SEEDANCE_25.equals(code)) payload.remove("aspect_ratio");
            return "image-to-video";
        }
        if (last || (happy && videos.size() > 1)) {
            throw new AiGatewayException(ErrorCode.VALIDATION_ERROR, "当前参考素材组合不受所选模型支持。");
        }
        if (!images.isEmpty()) payload.set("images", images);
        if (!videos.isEmpty()) {
            if (happy) payload.set("video", videos.get(0));
            else payload.set("videos", videos);
        }
        if (!audios.isEmpty()) payload.set("audios", audios);
        return "reference-to-video";
    }

    private static String mediaUrl(String url) {
        if (!url.startsWith("https://")) {
            throw new AiGatewayException(ErrorCode.VALIDATION_ERROR, "GPTProto 参考素材缺少可访问的 HTTPS 链接。");
        }
        return url;
    }

    public AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> poll(String id) throws IOException, InterruptedException {
        JsonNode data = send(request("predictions/" + checkedId(id) + "/result").GET().build(),id);
        return switch (data.path("status").asText("").toLowerCase(Locale.ROOT)) {
            case "created", "pending", "queued", "running", "processing" -> pending(id);
            case "failed", "error", "canceled", "cancelled" -> AiProviderExecutionOutcome.completed(
                new AiVideoProviderAdapter.VideoResult("FAILED", null, failureReason(data)), null);
            case "succeeded", "completed" -> {
                String url = data.path("outputs").path(0).asText("");
                if (!url.startsWith("https://")) throw new IOException("GPTProto 未返回可下载的视频。");
                yield AiProviderExecutionOutcome.completed(new AiVideoProviderAdapter.VideoResult("SUCCEEDED", url, null), null);
            }
            default -> throw new IOException("GPTProto 返回了未知任务状态。");
        };
    }

    private HttpRequest.Builder request(String path) {
        if (!configured()) throw new AiGatewayException(ErrorCode.AI_PROVIDER_DISABLED, "GPTProto 未配置服务端凭证。");
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer " + key).header("Accept", "application/json")
            .header("User-Agent", "AntShortTV/1.0");
    }

    static String failureReason(JsonNode data) {
        String error=data.path("error").asText("");
        if (error.contains("video editing")) {
            if (error.contains("video_url") && error.contains("seconds"))
                return "原视频时长不符合要求，请使用 4 至 30 秒的视频。";
            return "模型识别为视频编辑，请选择视频编辑，比例和时长跟随原视频。";
        }
        if (error.contains("content policy") || error.contains("SensitiveContent"))
            return "视频未通过内容审核，请检查提示词和参考素材。";
        if (error.contains("not valid") || error.contains("invalid parameter"))
            return "视频参数不符合模型要求，请检查参考素材、比例和时长。";
        return "GPTProto 未能生成视频。";
    }

    private JsonNode send(HttpRequest request) throws IOException, InterruptedException {
        return send(request,null);
    }

    private JsonNode send(HttpRequest request,String expectedId) throws IOException, InterruptedException {
        HttpResponse<String> reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        int status = reply.statusCode();
        if (status == 401 || status == 403) throw new AiGatewayException(ErrorCode.AI_AUTH_FAILED, "GPTProto 鉴权失败（HTTP " + status + "）。");
        if (status == 429) throw new AiGatewayException(ErrorCode.AI_RATE_LIMIT, "GPTProto 请求频率受限。");
        if (expectedId==null && (status == 400 || status == 422)) throw new AiGatewayException(ErrorCode.VALIDATION_ERROR, "GPTProto 未接受此请求（HTTP " + status + "）。");
        if (status < 200 || (status >= 300 && (expectedId==null || (status!=400 && status!=422)))) throw new IOException("GPTProto HTTP " + status);
        JsonNode body;
        try {
            body = json.readTree(reply.body());
        } catch (IOException ignored) {
            throw new IOException("GPTProto 返回了无效 JSON。");
        }
        if (expectedId!=null && body!=null && body.path("data").isObject()) {
            var data=(ObjectNode)body.path("data");
            if (data.has("id") && !expectedId.equals(data.path("id").asText())) throw new IOException("GPTProto 任务编号不匹配。");
            if (Set.of("failed","error","canceled","cancelled").contains(data.path("status").asText("").toLowerCase(Locale.ROOT))) {
                if (!expectedId.equals(data.path("id").asText()) || (data.hasNonNull("outputs")
                    && (!data.path("outputs").isArray() || !data.path("outputs").isEmpty())))
                    throw new IOException("GPTProto 失败回执不完整或存在冲突。");
                if (data.path("error").asText("").isBlank()) data.put("error",body.path("message").asText(""));
                return data;
            }
        }
        if (status>=300 || body == null || body.path("code").asInt() != 200 || !body.path("data").isObject()) {
            throw new IOException("GPTProto 返回了无效的任务结果。");
        }
        return body.path("data");
    }

    private static String checkedId(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}") || "null".equals(id)) {
            throw new IOException("GPTProto 未返回有效任务 ID。");
        }
        return id;
    }

    private static AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> pending(String id) {
        return AiProviderExecutionOutcome.accepted(null, id, POLL_INTERVAL, AiProviderReconciliationStatus.PENDING);
    }
}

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
import com.antshorttv.ai.AiSecretCodec;
import com.antshorttv.ai.AiTextRequest;
import com.antshorttv.ai.AiTextResponse;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class HappyWanVideoProviderAdapter extends AiProviderAdapter {
    public static final String CODE = "QIANWEN_HAPPYWAN";
    public static final Duration POLL_INTERVAL = Duration.ofSeconds(15);
    public static final Set<String> RATIOS = Set.of("adaptive", "21:9", "16:9", "4:3", "1:1", "3:4", "9:16");
    private static final String CREATE = "/services/aigc/video-generation/video-synthesis";

    private final AiSecretCodec secrets;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public HappyWanVideoProviderAdapter(AiSecretCodec secrets, ObjectMapper json) {
        this.secrets = secrets;
        this.json = json;
    }

    @Override public String providerCode() { return CODE; }

    @Override
    public AiTextResponse text(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiTextRequest request) {
        throw new UnsupportedOperationException("HappyWan only supports video.");
    }

    @Override
    public AiImageResponse image(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiImageRequest request) {
        throw new UnsupportedOperationException("HappyWan only supports video.");
    }

    public AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> submit(
        AiProviderConfigEntity config, AiModelEntity model, AiVideoTaskEntity task
    ) throws Exception {
        var input = json.createObjectNode().put("prompt", task.compiledPrompt == null ? task.prompt : task.compiledPrompt);
        var media = new ArrayList<Map<String, String>>();
        JsonNode refs = task.requestSnapshotJson == null ? json.createArrayNode() : json.readTree(task.requestSnapshotJson).path("references");
        for (JsonNode ref : refs) {
            String type = switch (ref.path("reference").path("mediaType").asText()) {
                case "IMAGE" -> "reference_image";
                case "VIDEO" -> "reference_video";
                case "AUDIO" -> "reference_audio";
                default -> throw invalid("HappyWan 参考素材类型不受支持。");
            };
            addMedia(media, type, ref.path("providerUrl").asText());
            if (ref.path("providerUrl").asText().isBlank()) throw invalid("HappyWan 参考素材缺少公网链接。");
        }
        boolean reference = !media.isEmpty();
        if (!reference) {
            addMedia(media, "first_frame", task.firstFrameUrl);
            addMedia(media, "last_frame", task.lastFrameUrl);
        }
        if (!media.isEmpty()) input.set("media", json.valueToTree(media));
        String payload = json.writeValueAsString(Map.of("model", model.getModelCode(), "input", input,
            "parameters", Map.of(
                "reference_task_type", reference ? "reference" : "auto",
                "resolution", task.resolution.toUpperCase(Locale.ROOT),
                "ratio", task.aspectRatio, "duration", task.durationSeconds,
                "audio", !Boolean.FALSE.equals(task.generateAudio), "watermark", Boolean.TRUE.equals(task.watermark))));
        JsonNode body = send(request(config, CREATE).header("X-DashScope-Async", "enable")
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload)).build());
        String id = checkedTaskId(body.path("output").path("task_id").asText());
        return accepted(body, id);
    }

    public AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> poll(
        AiProviderConfigEntity config, String taskId
    ) throws Exception {
        JsonNode body = send(request(config, "/tasks/" + checkedTaskId(taskId)).GET().build());
        JsonNode output = body.path("output");
        if (!taskId.equals(output.path("task_id").asText())) throw invalid("HappyWan 查询结果的任务 ID 不匹配。");
        String requestId = body.path("request_id").asText(null);
        return switch (output.path("task_status").asText()) {
            case "PENDING", "RUNNING" -> accepted(body, taskId);
            case "FAILED", "CANCELED" -> AiProviderExecutionOutcome.completed(
                new AiVideoProviderAdapter.VideoResult("FAILED", null, providerError(output, "HappyWan 任务失败或已取消。")), requestId);
            case "SUCCEEDED" -> AiProviderExecutionOutcome.completed(success(output, body.path("usage")), requestId);
            default -> throw invalid("HappyWan 任务状态未知，无法确认是否已生成或扣费。");
        };
    }

    public void testConnection(AiProviderConfigEntity config) throws Exception {
        send(request(config, "/tasks/?page_size=1").GET().build());
    }

    private AiVideoProviderAdapter.VideoResult success(JsonNode output, JsonNode usage) {
        String url = output.path("video_url").asText();
        if (!httpUrl(url)) throw invalid("HappyWan 未返回有效视频下载地址。");
        BigDecimal duration = positive(usage.path("output_video_duration"));
        BigDecimal billed = positive(usage.path("duration"));
        var metadata = json.createObjectNode();
        if (billed != null) metadata.put("billedVideoSeconds", billed);
        return new AiVideoProviderAdapter.VideoResult("SUCCEEDED", url, null, metadata.toString(), duration,
            usage.path("SR").canConvertToInt() ? usage.path("SR").asInt() + "p" : null,
            usage.path("ratio").asText(null), null, positive(usage.path("fps")), null, null, null, null);
    }

    public static BigDecimal positive(JsonNode value) {
        return value.isNumber() && value.decimalValue().signum() > 0 ? value.decimalValue() : null;
    }

    private void addMedia(ArrayList<Map<String, String>> media, String type, String url) {
        if (url == null || url.isBlank()) return;
        if (!httpUrl(url)) throw invalid("HappyWan 素材需要可访问的 HTTP 或 HTTPS 链接。");
        media.add(Map.of("type", type, "url", url));
    }

    private boolean httpUrl(String value) {
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String checkedTaskId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}")) throw invalid("HappyWan 未返回有效的任务 ID。");
        return id;
    }

    private AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> accepted(JsonNode body, String id) {
        return AiProviderExecutionOutcome.accepted(body.path("request_id").asText(null), id, POLL_INTERVAL,
            AiProviderReconciliationStatus.NOT_REQUIRED);
    }

    private HttpRequest.Builder request(AiProviderConfigEntity config, String path) {
        return HttpRequest.newBuilder(URI.create(config.getBaseUrl().replaceFirst("/+$", "") + path))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer " + secrets.requireDecrypted(config.getApiKeyCipher()));
    }

    private JsonNode send(HttpRequest request) throws Exception {
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        JsonNode body;
        try {
            body = json.readTree(response.body());
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            body = json.missingNode();
        }
        if (body == null) body = json.missingNode();
        if (status >= 200 && status < 300 && !body.hasNonNull("code")) {
            if (!body.isObject()) throw invalid("HappyWan 未返回有效 JSON。");
            return body;
        }
        ErrorCode error = switch (status) {
            case 400, 413, 422 -> ErrorCode.VALIDATION_ERROR;
            case 401, 403 -> ErrorCode.AI_PROVIDER_DISABLED;
            default -> ErrorCode.AI_PROVIDER_ERROR;
        };
        throw new AiGatewayException(error, providerError(body, "HappyWan HTTP " + status));
    }

    private String providerError(JsonNode node, String fallback) {
        String code = node.path("code").asText("");
        return (code.isBlank() ? "" : code + ": ") + node.path("message").asText(fallback);
    }

    private AiGatewayException invalid(String message) {
        return new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, message);
    }
}

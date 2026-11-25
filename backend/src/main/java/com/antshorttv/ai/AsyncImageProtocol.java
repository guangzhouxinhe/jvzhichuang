package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Gateway protocol only; task persistence and COS trust validation belong to the caller. */
public class AsyncImageProtocol {
    private final ObjectMapper json;
    public AsyncImageProtocol(ObjectMapper json) { this.json = json; }

    public Map<String, Object> body(String model, AiImageRequest request) {
        if (model == null || model.isBlank() || request == null || request.prompt() == null || request.prompt().isBlank())
            throw invalid("异步生图模型与提示词不能为空。");
        int count = request.count() == null ? 1 : request.count();
        if (count < 1 || count > 4) throw invalid("异步生图张数须为 1～4。");
        var body = new LinkedHashMap<String, Object>();
        body.put("model", model);
        body.put("prompt", request.prompt() + (request.negativePrompt() == null || request.negativePrompt().isBlank()
            ? "" : "\n\n请避免以下内容：" + request.negativePrompt()));
        body.put("n", count);
        String size = request.size();
        if (size == null || size.isBlank()) size = switch (request.aspectRatio() == null ? "" : request.aspectRatio()) {
            case "1:1" -> "1024x1024";
            case "3:4" -> "768x1024";
            case "4:3" -> "1024x768";
            case "16:9" -> "1536x864";
            case "9:16" -> "864x1536";
            default -> "auto";
        };
        body.put("size", size);
        if (request.quality() != null && !request.quality().isBlank() && !"STANDARD".equalsIgnoreCase(request.quality()))
            body.put("quality", request.quality());
        if (request.outputFormat() != null && !request.outputFormat().isBlank()) body.put("output_format", request.outputFormat());
        if (request.referenceImages() != null && !request.referenceImages().isEmpty()) {
            if (request.referenceImages().size() > 4 || request.referenceImages().stream().anyMatch(v -> v == null || v.isBlank()))
                throw invalid("参考图须为 1～4 个有效地址。");
            body.put("images", request.referenceImages().stream().map(v -> Map.of("image_url", v)).toList());
        }
        return body;
    }

    public Accepted accepted(JsonNode root, Instant now) {
        String id = root.path("task_id").asText();
        path(id);
        if (!"processing".equals(root.path("status").asText())
            || !root.path("expires_at").isIntegralNumber() || root.path("expires_at").asLong() <= now.getEpochSecond()
            || !path(id).equals(root.path("poll_url").asText())
            || root.has("id") && !id.equals(root.path("id").asText())) throw invalid("异步任务受理响应不完整或查询路径不可信，禁止自动重提。");
        return new Accepted(id, root.path("expires_at").asLong());
    }

    public Result result(String expectedId, JsonNode root) {
        path(expectedId);
        if (!expectedId.equals(root.path("task_id").asText())
            || root.has("id") && !expectedId.equals(root.path("id").asText())) throw invalid("异步任务响应标识不匹配。");
        String state = root.path("status").asText();
        if ("processing".equals(state)) return new Result(state, List.of(), null);
        if ("failed".equals(state)) return new Result(state, List.of(), root.path("error").path("message").asText("异步生图失败。"));
        if (!"completed".equals(state)) throw invalid("异步任务状态无法识别。");
        JsonNode data = root.path("result").path("data");
        if (!data.isArray() || data.isEmpty() || data.size() > 4) throw invalid("异步生图未返回有效图片列表。");
        List<String> urls = new ArrayList<>();
        for (JsonNode item : data) {
            if (!item.path("url").isTextual() || item.path("url").asText().isBlank()) throw invalid("异步生图图片地址为空。");
            urls.add(item.path("url").asText());
        }
        return new Result(state, List.copyOf(urls), null);
    }

    public String path(String taskId) {
        if (taskId == null || !taskId.matches("imgtask_[0-9a-f]{32}")) throw invalid("异步任务标识无效。");
        return "/v1/images/tasks/" + taskId;
    }

    public JsonNode parse(String body) {
        try {
            JsonNode root=json.readTree(body);
            if(root==null || !root.isObject()) throw invalid("异步生图响应必须为 JSON 对象。");
            return root;
        }
        catch (Exception failure) { throw invalid("异步生图响应不是有效 JSON。"); }
    }
    private AiGatewayException invalid(String message) { return new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, message); }
    public record Accepted(String taskId, long expiresAt) {}
    public record Result(String status, List<String> urls, String error) {}
}

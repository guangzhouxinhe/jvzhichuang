package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class AgCloudAsyncImageProtocol {
    static final String MODEL = "sp-gpt-image-2";
    static final String PATH = "/sp/v1/images/generations";
    private final AsyncImageProtocol common;

    AgCloudAsyncImageProtocol(ObjectMapper json) { common = new AsyncImageProtocol(json); }

    static boolean matches(String provider, String model) {
        return AgCloudImageAdapter.CODE.equalsIgnoreCase(provider) && MODEL.equals(model);
    }

    Map<String, Object> body(String model, AiImageRequest request) {
        var body = common.body(model, request);
        if (body.remove("images") != null) body.put("image_urls", request.referenceImages());
        if ("auto".equals(body.get("size"))) body.remove("size");
        return body;
    }

    AsyncImageProtocol.Accepted accepted(JsonNode root, Instant now, int timeoutSeconds) {
        String id = root.path("id").asText();
        path(id);
        return new AsyncImageProtocol.Accepted(id, now.plusSeconds(timeoutSeconds).getEpochSecond());
    }

    String path(String id) {
        if (!validId(id)) throw invalid();
        return PATH + "/" + id;
    }

    static boolean validId(String id) { return id != null && id.matches("gen_[A-Za-z0-9_-]{1,128}"); }

    AsyncImageProtocol.Result result(String id, JsonNode root) {
        if (!id.equals(root.path("id").asText()) || root.has("model") && !MODEL.equals(root.path("model").asText())) throw invalid();
        return switch (root.path("status").asText()) {
            case "queued", "running" -> new AsyncImageProtocol.Result("processing", List.of(), null);
            case "failed" -> new AsyncImageProtocol.Result("failed", List.of(), "AGCloud 异步生图失败，请按任务编号核查上游结果。");
            case "timeout" -> new AsyncImageProtocol.Result("failed", List.of(), ImageGenerationTimeout.MESSAGE);
            case "succeeded" -> new AsyncImageProtocol.Result("completed", outputs(root.path("data")), null);
            default -> throw invalid();
        };
    }

    private List<String> outputs(JsonNode data) {
        if (!data.isArray() || data.isEmpty() || data.size() > 4) throw invalid();
        List<String> values = new ArrayList<>();
        for (JsonNode item : data) {
            String base64 = item.path("b64_json").asText("");
            String url = item.path("url").asText("");
            if (!base64.isBlank()) values.add(AgCloudAsyncImageStorage.BASE64 + base64);
            else if (url.startsWith("https://")) values.add(url);
            else throw invalid();
        }
        return values;
    }

    private AiGatewayException invalid() {
        return new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, "AGCloud 异步生图响应格式无效。");
    }
}

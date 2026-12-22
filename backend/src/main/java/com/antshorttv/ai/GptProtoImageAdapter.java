package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
final class GptProtoImageAdapter extends AiProviderAdapter {
    static final String CODE = "GPTPROTO_IMAGE";
    static final String MODEL = "gpt-image-2.5-sunburst";

    @Override public String providerCode() { return CODE; }

    @Override public AiTextResponse text(AiProviderEntity p, AiProviderConfigEntity c, AiModelEntity m, AiTextRequest r) {
        throw new AiGatewayException(ErrorCode.AI_PROVIDER_NOT_SUPPORTED, "GPTProto 生图线路不支持文本。");
    }

    @Override public AiImageResponse image(AiProviderEntity p, AiProviderConfigEntity c, AiModelEntity m, AiImageRequest r) {
        throw new AiGatewayException(ErrorCode.AI_PROVIDER_NOT_SUPPORTED, "Sunburst 仅支持异步生图队列。");
    }

    static boolean matches(String provider, String model) {
        return CODE.equalsIgnoreCase(provider) && MODEL.equals(model);
    }

    static Map<String,Object> body(AsyncImageProtocol common, AiImageRequest image) {
        var body = common.body(MODEL, image);
        body.remove("model");
        body.remove("output_format");
        body.put("enable_sync_mode", false);
        body.put("response_format", "url");
        body.putIfAbsent("quality", "auto");
        if (body.remove("images") != null) {
            var urls = new ArrayList<String>();
            var inline = new ArrayList<String>();
            for (String value : image.referenceImages()) {
                if (value.startsWith("data:")) inline.add(value);
                else urls.add(value);
            }
            if (!urls.isEmpty()) body.put("images", urls);
            if (!inline.isEmpty()) body.put("base64_images", inline);
        }
        return body;
    }

    static String submitPath(Map<String,Object> body) {
        return "/api/v3/openai/" + MODEL + (body.containsKey("images") || body.containsKey("base64_images")
            ? "/image-edit" : "/text-to-image");
    }

    static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,128}") && !"null".equals(id);
    }

    static String pollPath(String id) {
        if (!validId(id)) throw invalid();
        return "/api/v3/predictions/" + id + "/result";
    }

    private static JsonNode data(JsonNode root) {
        var data = root.path("data");
        if (root.path("code").asInt() != 200 || !validId(data.path("id").asText(null))) throw invalid();
        return data;
    }

    static AsyncImageProtocol.Accepted accepted(JsonNode root) {
        return new AsyncImageProtocol.Accepted(data(root).path("id").asText(),
            Instant.now().plusSeconds(ImageGenerationTimeout.SECONDS).getEpochSecond());
    }

    static AsyncImageProtocol.Result result(String id, JsonNode root) {
        var data = data(root);
        if (!id.equals(data.path("id").asText())) throw invalid();
        return switch (data.path("status").asText().toLowerCase(Locale.ROOT)) {
            case "created", "pending", "queued", "running", "processing" ->
                new AsyncImageProtocol.Result("processing", List.of(), null);
            case "failed", "error", "canceled", "cancelled" ->
                new AsyncImageProtocol.Result("failed", List.of(), "GPTProto 异步生图失败，请按任务编号核查上游结果。");
            case "timeout" -> new AsyncImageProtocol.Result("failed", List.of(), ImageGenerationTimeout.MESSAGE);
            case "completed", "succeeded" -> {
                var outputs = data.path("outputs");
                if (!outputs.isArray() || outputs.isEmpty() || outputs.size() > 4) throw invalid();
                var urls = new ArrayList<String>();
                for (var output : outputs) {
                    String url = output.isTextual() ? output.asText() : output.path("url").asText();
                    if (!url.startsWith("https://")) throw invalid();
                    urls.add(url);
                }
                yield new AsyncImageProtocol.Result("completed", urls, null);
            }
            default -> throw invalid();
        };
    }

    private static AiGatewayException invalid() {
        return new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, "GPTProto 任务标识或生图响应无效。");
    }
}

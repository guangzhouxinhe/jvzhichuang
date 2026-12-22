package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** 信计 Gemini 原生协议；只转换图片协议，不改变平台任务、存储和计费。 */
final class GeminiNativeImageClient {
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private final AiSecretCodec secrets;
    private final ObjectMapper json;
    private final String provider;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    GeminiNativeImageClient(AiSecretCodec secrets, ObjectMapper json) {
        this(secrets, json, "Gemini");
    }

    GeminiNativeImageClient(AiSecretCodec secrets, ObjectMapper json, String provider) {
        this.secrets = secrets; this.json = json; this.provider = provider;
    }

    AiImageResponse generate(AiProviderConfigEntity config, AiModelEntity model,
                            AiImageRequest input, String idempotencyKey, int timeoutSeconds) {
        long started = System.currentTimeMillis();
        try {
            List<Map<String, Object>> parts = new ArrayList<>();
            String prompt = input.prompt() == null ? "" : input.prompt();
            if (input.negativePrompt() != null && !input.negativePrompt().isBlank()) prompt += "\nAvoid: " + input.negativePrompt();
            parts.add(Map.of("text", prompt));
            for (String reference : input.referenceImages() == null ? List.<String>of() : input.referenceImages())
                parts.add(Map.of("inlineData", reference(reference)));
            Map<String, Object> image = new LinkedHashMap<>();
            if (input.aspectRatio() != null && !input.aspectRatio().isBlank()) image.put("aspectRatio", input.aspectRatio());
            if (input.size() != null && Set.of("1K", "2K", "4K").contains(input.size())) image.put("imageSize", input.size());
            Map<String, Object> generation = new LinkedHashMap<>();
            generation.put("responseModalities", List.of("TEXT", "IMAGE"));
            generation.put("imageConfig", image);
            if (input.count() != null && input.count() > 1) generation.put("candidateCount", input.count());
            var payload = Map.of("contents", List.of(Map.of("role", "user", "parts", parts)), "generationConfig", generation);
            var request = authorized(config, "/v1beta", "/models/" + modelCode(model) + ":generateContent")
                .timeout(Duration.ofSeconds(Math.max(1, timeoutSeconds)))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", idempotencyKey == null || idempotencyKey.isBlank() ? UUID.randomUUID().toString() : idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
            // 不重试：网关的 Idempotency-Key 去重保证尚未确认。
            JsonNode root = send(request);
            List<String> images = new ArrayList<>();
            for (JsonNode candidate : root.path("candidates")) for (JsonNode part : candidate.path("content").path("parts")) {
                JsonNode inline = part.has("inlineData") ? part.path("inlineData") : part.path("inline_data");
                String mime = inline.path("mimeType").asText(inline.path("mime_type").asText(""));
                String data = inline.path("data").asText("");
                if (!mime.startsWith("image/") || data.isBlank()) continue;
                validateImage(mime, data);
                images.add("data:" + mime + ";base64," + data);
            }
            if (images.isEmpty()) throw invalid(provider + " 响应未包含有效图片。");
            return new AiImageResponse(images, root.path("responseId").asText(null),
                Math.max(1, System.currentTimeMillis() - started), Map.of("provider", provider));
        } catch (AiGatewayException e) { throw e;
        } catch (HttpTimeoutException e) { throw ImageGenerationTimeout.failure(null);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR, "Gemini 请求已中断。");
        } catch (Exception e) { throw new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR, "Gemini 图片请求失败：" + e.getClass().getSimpleName()); }
    }

    void testConnection(AiProviderConfigEntity config, AiModelEntity model) {
        try {
            String code = modelCode(model);
            if (bearerCatalog()) {
                JsonNode root = send(authorized(config, "/v1", "/models").timeout(Duration.ofSeconds(30)).GET().build());
                for (JsonNode item : root.path("data")) if (code.equals(item.path("id").asText())) return;
                throw new AiGatewayException(ErrorCode.AI_MODEL_NOT_FOUND, provider + " 模型列表中未找到配置的真实模型编码：" + code);
            }
            String expected = "models/" + code;
            String token = "";
            Set<String> seen = new HashSet<>();
            do {
                String suffix = "/models" + (token.isEmpty() ? "" : "?pageToken=" + java.net.URLEncoder.encode(token, java.nio.charset.StandardCharsets.UTF_8));
                JsonNode root = send(authorized(config, "/v1beta", suffix).timeout(Duration.ofSeconds(30)).GET().build());
                for (JsonNode item : root.path("models")) if (expected.equals(item.path("name").asText())) return;
                token = root.path("nextPageToken").asText("");
            } while (!token.isEmpty() && seen.add(token) && seen.size() < 20);
            throw new AiGatewayException(ErrorCode.AI_MODEL_NOT_FOUND, "Gemini 模型列表中未找到配置的真实模型编码：" + modelCode(model));
        } catch (AiGatewayException e) { throw e;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR, "Gemini 模型查询已中断。");
        } catch (Exception e) { throw new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR, "Gemini 模型查询失败：" + e.getClass().getSimpleName()); }
    }

    private boolean bearerCatalog() {
        return AgCloudImageAdapter.CODE.equalsIgnoreCase(provider) || GptProtoImageAdapter.CODE.equalsIgnoreCase(provider);
    }

    private String modelCode(AiModelEntity model) {
        String code = model.getModelCode();
        if (code == null || !code.matches("[a-zA-Z0-9._-]+")) throw invalid("Gemini 真实模型编码不合法。");
        return code;
    }

    private HttpRequest.Builder authorized(AiProviderConfigEntity config, String version, String suffix) {
        if (config.getApiKeyCipher() == null || config.getApiKeyCipher().isBlank())
            throw new AiGatewayException(ErrorCode.AI_AUTH_FAILED, provider + " 未配置 API Key。");
        String base = config.getBaseUrl().replaceAll("/+$", "");
        base = base.replaceFirst("/v1(?:beta)?$", "");
        var request = HttpRequest.newBuilder(URI.create(base + version + suffix));
        String key = secrets.requireDecrypted(config.getApiKeyCipher());
        return bearerCatalog() ? request.header("Authorization", "Bearer " + key)
            : request.header("x-goog-api-key", key);
    }

    private JsonNode send(HttpRequest request) throws Exception {
        // 超时覆盖完整响应体，避免只等到响应头后无限等待分块数据。
        var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response = pending.get(request.timeout().orElse(Duration.ofSeconds(30)).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            pending.cancel(true); throw new HttpTimeoutException("Gemini response timeout");
        } catch (InterruptedException e) { pending.cancel(true); throw e; }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                ErrorCode code = switch (response.statusCode()) {
                    case 401, 403 -> ErrorCode.AI_AUTH_FAILED;
                    case 429 -> ErrorCode.AI_RATE_LIMIT;
                    default -> response.statusCode() >= 500 ? ErrorCode.AI_PROVIDER_ERROR : ErrorCode.AI_RESPONSE_INVALID;
                };
                // 不回显上游响应正文，避免密钥或图片数据进入日志。
                throw new AiGatewayException(code, provider + " 返回 HTTP " + response.statusCode());
            }
            byte[] bytes = response.body();
            if (bytes.length > 64 * 1024 * 1024) throw invalid("Gemini 响应过大。");
            JsonNode root = json.readTree(bytes);
            if (root == null) throw invalid("Gemini 响应为空。");
            return root;
    }

    private Map<String, String> reference(String source) throws Exception {
        String mime, data;
        if (source.startsWith("data:image/")) {
            int comma = source.indexOf(',');
            if (comma < 0 || !source.substring(0, comma).endsWith(";base64")) throw invalid("参考图格式错误。");
            mime = source.substring(5, comma - 7); data = source.substring(comma + 1);
        } else {
            URI uri = URI.create(source);
            if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getUserInfo() != null) throw invalid("参考图地址无效。");
            // 只下载图片，不转发网关鉴权，也不跟随重定向。
            var response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                mime = response.headers().firstValue("Content-Type").orElse("").split(";")[0].trim();
                if (response.statusCode() != 200 || !mime.startsWith("image/")) throw invalid("参考图下载失败。");
                byte[] bytes = stream.readNBytes(MAX_IMAGE_BYTES + 1);
                if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) throw invalid("参考图超出大小限制。");
                data = Base64.getEncoder().encodeToString(bytes);
            }
        }
        validateImage(mime, data);
        return Map.of("mimeType", mime, "data", data);
    }

    private void validateImage(String mime, String data) {
        if (!Set.of("image/png", "image/jpeg", "image/webp", "image/gif").contains(mime)
            || data.length() > (MAX_IMAGE_BYTES + 2L) / 3 * 4) throw invalid("图片格式或大小不合法。");
        try {
            byte[] bytes = Base64.getDecoder().decode(data);
            if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) throw invalid("图片为空或过大。");
        } catch (IllegalArgumentException e) { throw invalid("图片 Base64 无效。"); }
    }

    private AiGatewayException invalid(String message) { return new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, message); }
}

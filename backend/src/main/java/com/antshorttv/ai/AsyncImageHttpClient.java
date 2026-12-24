package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

/** One bounded HTTP operation per call; never blocks a worker waiting for image generation. */
public class AsyncImageHttpClient {
    private final ObjectMapper json;
    private final AsyncImageProtocol protocol;
    private final AgCloudAsyncImageProtocol agcloud;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    public AsyncImageHttpClient(ObjectMapper json) {
        this.json = json; this.protocol = new AsyncImageProtocol(json); this.agcloud = new AgCloudAsyncImageProtocol(json);
    }

    public AsyncImageProtocol.Accepted submit(String origin, String key, String model, AiImageRequest image) {
        return submit(origin, key, model, image, null, null);
    }

    public AsyncImageProtocol.Accepted submit(String origin, String key, String model, AiImageRequest image,
        String provider, String idempotencyKey) {
        boolean sp = AgCloudAsyncImageProtocol.matches(provider, model);
        var body = sp ? agcloud.body(model, image) : protocol.body(model, image);
        String path = sp ? AgCloudAsyncImageProtocol.PATH
            : body.containsKey("images") ? "/v1/images/edits/async" : "/v1/images/generations/async";
        try {
            var request = builder(origin, key, path).timeout(Duration.ofSeconds(sp ? 30 : image.timeoutSeconds()));
            if (sp) request.header("Idempotency-Key", idempotencyKey);
            var response = http.send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                sp ? limitedJson(64 * 1024) : HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 202) throw failure("异步提交返回 HTTP " + response.statusCode() + "，需核查受理结果后再决定是否重提。");
            var root = protocol.parse(response.body());
            return sp ? agcloud.accepted(root, Instant.now(), image.timeoutSeconds()) : protocol.accepted(root, Instant.now());
        } catch (AiGatewayException failure) { throw failure; }
        catch (java.net.http.HttpTimeoutException failure) { throw ImageGenerationTimeout.failure(null); }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw failure("异步提交被中断，结果不明，禁止自动重提。"); }
        catch (Exception failure) { throw failure("异步提交响应未确认，禁止自动重提。"); }
    }

    public Poll poll(String origin, String key, String taskId) {
        return poll(origin, key, taskId, 30);
    }

    public Poll poll(String origin, String key, String taskId, int remainingSeconds) {
        return poll(origin, key, taskId, null, remainingSeconds);
    }

    public Poll poll(String origin, String key, String taskId, String provider, int remainingSeconds) {
        boolean sp = AgCloudImageAdapter.CODE.equalsIgnoreCase(provider);
        try {
            var response = http.send(builder(origin, key, sp ? agcloud.path(taskId) : protocol.path(taskId))
                .timeout(Duration.ofSeconds(Math.max(1, Math.min(30, remainingSeconds)))).GET().build(),
                sp ? limitedJson(32 * 1024 * 1024) : HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            int delay = 3;
            try { delay = Math.max(3, Math.min(300, Integer.parseInt(response.headers().firstValue("Retry-After").orElse("3")))); }
            catch (NumberFormatException ignored) { /* Keep the documented default for non-numeric retry headers. */ }
            if (status == 408 || status == 429 || status >= 500) return new Poll(null, Math.max(delay, 10), status);
            if (status != 200) throw failure("异步查询返回 HTTP " + status + "，请核查任务和提交凭据。");
            var root = protocol.parse(response.body());
            return new Poll(sp ? agcloud.result(taskId, root) : protocol.result(taskId, root), delay, status);
        } catch (AiGatewayException failure) { throw failure; }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw failure("异步查询被中断。"); }
        catch (java.io.IOException failure) { return new Poll(null, 10, 0); }
    }

    private HttpResponse.BodyHandler<String> limitedJson(int maxBytes) {
        return info -> {
            var body = HttpResponse.BodySubscribers.ofString(java.nio.charset.StandardCharsets.UTF_8);
            return new HttpResponse.BodySubscriber<>() {
                private java.util.concurrent.Flow.Subscription subscription;
                private long size;
                public java.util.concurrent.CompletionStage<String> getBody() { return body.getBody(); }
                public void onSubscribe(java.util.concurrent.Flow.Subscription value) {
                    subscription = value;
                    body.onSubscribe(value);
                }
                public void onNext(java.util.List<java.nio.ByteBuffer> buffers) {
                    for (var buffer : buffers) size += buffer.remaining();
                    if (size <= maxBytes) body.onNext(buffers);
                    else {
                        subscription.cancel();
                        body.onError(failure("AGCloud 异步查询响应超过大小限制。"));
                    }
                }
                public void onError(Throwable error) { body.onError(error); }
                public void onComplete() { body.onComplete(); }
            };
        };
    }

    void checkImageCatalog(String origin, String key, java.util.Set<String> expected) throws Exception {
        var response = http.send(builder(origin, key, "/v1/models").GET().build(), limitedJson(2 * 1024 * 1024));
        if (response.statusCode() != 200) throw failure("模型列表返回 HTTP " + response.statusCode());
        var missing = new java.util.TreeSet<>(expected);
        for (var item : json.readTree(response.body()).path("data")) missing.remove(item.path("id").asText());
        if (!missing.isEmpty()) throw failure("模型列表缺少：" + String.join(", ", missing));
    }

    private HttpRequest.Builder builder(String origin, String key, String path) {
        URI base = URI.create(origin.replaceAll("/+$", "").replaceFirst("/v1$", ""));
        if (!("http".equals(base.getScheme()) || "https".equals(base.getScheme())) || base.getHost() == null
            || base.getRawUserInfo() != null || base.getRawQuery() != null || base.getRawFragment() != null
            || !(base.getPath().isEmpty() || "/".equals(base.getPath()))) throw failure("网关地址无效。");
        // Construct paths locally; never forward Bearer credentials to response-provided URLs.
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json").header("Authorization", "Bearer " + key);
    }
    private AiGatewayException failure(String message) { return new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR, message); }
    public record Poll(AsyncImageProtocol.Result result, int retryAfterSeconds, int httpStatus) {}
}

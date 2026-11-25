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
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    public AsyncImageHttpClient(ObjectMapper json) { this.json = json; this.protocol = new AsyncImageProtocol(json); }

    public AsyncImageProtocol.Accepted submit(String origin, String key, String model, AiImageRequest image) {
        var body = protocol.body(model, image);
        String path = body.containsKey("images") ? "/v1/images/edits/async" : "/v1/images/generations/async";
        try {
            var response = http.send(builder(origin, key, path).POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 202) throw failure("异步提交返回 HTTP " + response.statusCode() + "，需核查受理结果后再决定是否重提。");
            return protocol.accepted(protocol.parse(response.body()), Instant.now());
        } catch (AiGatewayException failure) { throw failure; }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw failure("异步提交被中断，结果不明，禁止自动重提。"); }
        catch (Exception failure) { throw failure("异步提交响应未确认，禁止自动重提。"); }
    }

    public Poll poll(String origin, String key, String taskId) {
        try {
            var response = http.send(builder(origin, key, protocol.path(taskId)).GET().build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            int delay = 3;
            try { delay = Math.max(3, Math.min(300, Integer.parseInt(response.headers().firstValue("Retry-After").orElse("3")))); }
            catch (NumberFormatException ignored) { /* Keep the documented default for non-numeric retry headers. */ }
            if (status == 408 || status == 429 || status >= 500) return new Poll(null, Math.max(delay, 10), status);
            if (status != 200) throw failure("异步查询返回 HTTP " + status + "，请核查任务和提交凭据。");
            return new Poll(protocol.result(taskId, protocol.parse(response.body())), delay, status);
        } catch (AiGatewayException failure) { throw failure; }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw failure("异步查询被中断。"); }
        catch (java.io.IOException failure) { return new Poll(null, 10, 0); }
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

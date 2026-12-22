package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AsyncImageHttpClientTest {
    HttpServer server;
    String origin;
    final String id = "imgtask_0123456789abcdef0123456789abcdef";
    final ObjectMapper json = new ObjectMapper();
    final AsyncImageHttpClient client = new AsyncImageHttpClient(json);
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start(); origin = "http://127.0.0.1:" + server.getAddress().getPort();
    }
    @AfterEach void stop() { server.stop(0); }

    @Test void sunburstUsesNativeAsyncSubmissionAndPollsOnlyTheOriginalPrediction() throws Exception {
        var received = new AtomicReference<com.fasterxml.jackson.databind.JsonNode>();
        var submits = new AtomicInteger();
        server.createContext("/api/v3/openai/gpt-image-2.5-sunburst/", exchange -> {
            var body = json.readTree(exchange.getRequestBody());
            received.set(body);
            submits.incrementAndGet();
            String scene = body.has("images") ? "image-edit" : "text-to-image";
            if (!exchange.getRequestURI().getPath().endsWith("/" + scene)) {
                exchange.sendResponseHeaders(404, -1); exchange.close(); return;
            }
            byte[] bytes = """
                {"code":200,"data":{"id":"a-b_1","status":"created","urls":{"get":"https://other.invalid"}}}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        var polls = new AtomicInteger();
        server.createContext("/api/v3/predictions/a-b_1/result", exchange -> {
            if (polls.incrementAndGet() == 1) {
                exchange.getResponseHeaders().add("Retry-After", "17");
                exchange.sendResponseHeaders(429,-1); exchange.close(); return;
            }
            byte[] bytes = """
                {"code":200,"data":{"id":"a-b_1","status":"completed","outputs":["https://cdn.example/img.png"]}}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        String provider = "GPTPROTO_IMAGE";
        for (var refs : List.of(List.<String>of(), List.of("https://cdn.example/a.png"))) {
            var accepted = client.submit(origin, "test", "gpt-image-2.5-sunburst",
                new AiImageRequest("prop", null, null, "9:16", 1, refs), provider, "key");
            assertThat(accepted.taskId()).isEqualTo("a-b_1");
            assertThat(received.get().path("enable_sync_mode").asBoolean(true)).isFalse();
            assertThat(received.get().path("size").asText()).isEqualTo("864x1536");
            if (!refs.isEmpty()) assertThat(received.get().path("images").path(0).asText()).isEqualTo(refs.get(0));
        }
        assertThat(client.poll(origin,"test","a-b_1",provider,30).retryAfterSeconds()).isEqualTo(17);
        assertThat(client.poll(origin,"test","a-b_1",provider,30).result().urls()).containsExactly("https://cdn.example/img.png");
        assertThat(submits.get()).isEqualTo(2);
        assertThatThrownBy(() -> client.poll(origin,"test","../bad",provider,30)).isInstanceOf(AiGatewayException.class);
    }

    @Test void sunburstResultIsBoundToItsExecutionAndPrediction() {
        var source = new AsyncImageSource("test-123","ap-guangzhou","materials/gptproto-generated/12/");
        String path = "materials/gptproto-generated/12/a-b_1-0/original.png";
        String url = "https://test-123.cos.ap-guangzhou.myqcloud.com/" + path;
        assertThat(source.key(url,"a-b_1",0)).isEqualTo(path);
        assertThatThrownBy(() -> source.key(url,"other",0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void submitsReferencesToEditEndpointAndPollsSameTask() throws Exception {
        AtomicReference<String> request = new AtomicReference<>();
        server.createContext("/v1/images/edits/async", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = ("{\"task_id\":\"" + id + "\",\"status\":\"processing\",\"expires_at\":4102444800,\"poll_url\":\"/v1/images/tasks/" + id + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.createContext("/v1/images/tasks/" + id, exchange -> {
            byte[] bytes = ("{\"task_id\":\"" + id + "\",\"status\":\"processing\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Retry-After", "7");
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        var accepted = client.submit(origin + "/v1", "test", "gpt-image-2.6",
            new AiImageRequest("角色", null, null, "1:1", 1, List.of("https://example.com/ref.png")));
        assertThat(accepted.taskId()).isEqualTo(id);
        assertThat(json.readTree(request.get()).path("images").get(0).path("image_url").asText()).isEqualTo("https://example.com/ref.png");
        var poll = client.poll(origin, "test", id);
        assertThat(poll.result().status()).isEqualTo("processing");
        assertThat(poll.retryAfterSeconds()).isEqualTo(7);
    }

    @Test void doesNotFollowSubmitRedirectOrAutomaticallyResubmit() {
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/v1/images/generations/async", exchange -> {
            requests.incrementAndGet(); exchange.getResponseHeaders().add("Location", "/untrusted");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/untrusted", exchange -> { requests.incrementAndGet(); exchange.sendResponseHeaders(200, -1); exchange.close(); });
        assertThatThrownBy(() -> client.submit(origin, "test", "gpt-image-2",
            new AiImageRequest("角色", null, null, "1:1", 1, List.of()))).isInstanceOf(AiGatewayException.class);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void rateLimitRetainsOriginalTaskForLaterPolling() {
        server.createContext("/v1/images/tasks/" + id, exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "20"); exchange.sendResponseHeaders(429, -1); exchange.close();
        });
        var result = client.poll(origin, "test", id);
        assertThat(result.httpStatus()).isEqualTo(429);
        assertThat(result.result()).isNull();
        assertThat(result.retryAfterSeconds()).isEqualTo(20);
    }

    @Test void submitsAndPollsAgCloudSpEndpoint() throws Exception {
        server.createContext("/sp/v1/images/generations", exchange -> {
            byte[] bytes = "{\"id\":\"gen_abc\",\"status\":\"queued\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.createContext("/sp/v1/images/generations/gen_abc", exchange -> {
            byte[] bytes = "{\"id\":\"gen_abc\",\"status\":\"succeeded\",\"data\":[{\"url\":\"https://cdn.example/image.png\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        var accepted = client.submit(origin, "test", "sp-gpt-image-2",
            new AiImageRequest("角色", null, null, "1:1", 1, List.of()), "AGCloud", "key-1");
        assertThat(accepted.taskId()).isEqualTo("gen_abc");
        assertThat(client.poll(origin, "test", "gen_abc", "AGCloud", 30).result().urls())
            .containsExactly("https://cdn.example/image.png");
    }
}

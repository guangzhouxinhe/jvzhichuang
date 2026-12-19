package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiModelEntity;
import com.antshorttv.ai.AiProviderConfigEntity;
import com.antshorttv.ai.AiSecretCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class HappyWanVideoProviderAdapterTest {
    @Test
    void submitAndPollUseNativeProtocolAndKeepBilledSecondsSeparate() throws Exception {
        var json = new ObjectMapper();
        var codec = new AiSecretCodec("happywan-test-secret");
        var requestBody = new AtomicReference<JsonNode>();
        var auth = new AtomicReference<String>();
        var async = new AtomicReference<String>();
        var state = new AtomicReference<>("RUNNING");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/services/aigc/video-generation/video-synthesis", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            async.set(exchange.getRequestHeaders().getFirst("X-DashScope-Async"));
            requestBody.set(json.readTree(exchange.getRequestBody()));
            respond(exchange, "POST", """
                {"request_id":"r-submit","output":{"task_id":"task-1","task_status":"PENDING"}}
                """);
        });
        server.createContext("/api/v1/tasks/task-1", exchange -> respond(exchange, "GET", """
            {"request_id":"r-poll","output":{"task_id":"task-1","task_status":"%s",
             "video_url":"https://cdn.example/video.mp4","code":"InvalidParameter","message":"bad input"},
             "usage":{"input_video_duration":3,"output_video_duration":5.25,"duration":8.25,"fps":24,"SR":720,"ratio":"16:9"}}
            """.formatted(state.get())));
        server.start();
        try {
            var config = new AiProviderConfigEntity();
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/");
            config.setApiKeyCipher(codec.encrypt("fake-key"));
            var model = new AiModelEntity();
            model.setModelCode("happywan");
            var task = new AiVideoTaskEntity();
            task.prompt = "Ocean waves";
            task.resolution = "720p";
            task.aspectRatio = "16:9";
            task.durationSeconds = 5;
            task.generateAudio = false;
            task.requestSnapshotJson = """
                {"references":[{"providerUrl":"https://cdn.example/reference.mp4","reference":{"mediaType":"VIDEO"}}]}
                """;
            var adapter = new HappyWanVideoProviderAdapter(codec, json);
            var accepted = adapter.submit(config, model, task);
            assertThat(accepted.externalTaskId()).isEqualTo("task-1");
            assertThat(accepted.pollAfter()).isEqualTo(Duration.ofSeconds(15));
            assertThat(auth.get()).isEqualTo("Bearer fake-key");
            assertThat(async.get()).isEqualTo("enable");
            assertThat(requestBody.get().at("/input/media/0/type").asText()).isEqualTo("reference_video");
            assertThat(requestBody.get().at("/parameters/reference_task_type").asText()).isEqualTo("reference");
            assertThat(requestBody.get().at("/parameters/audio").asBoolean()).isFalse();
            assertThat(requestBody.get().at("/parameters/resolution").asText()).isEqualTo("720P");

            assertThat(adapter.poll(config, "task-1").pollAfter()).isEqualTo(Duration.ofSeconds(15));
            state.set("SUCCEEDED");
            var result = adapter.poll(config, "task-1").response();
            assertThat(result.videoUrl()).isEqualTo("https://cdn.example/video.mp4");
            assertThat(result.durationSeconds()).isEqualByComparingTo("5.25");
            assertThat(json.readTree(result.metadataJson()).path("billedVideoSeconds").decimalValue()).isEqualByComparingTo("8.25");
            state.set("FAILED");
            assertThat(adapter.poll(config, "task-1").response().errorMessage()).isEqualTo("InvalidParameter: bad input");
            state.set("UNKNOWN");
            assertThatThrownBy(() -> adapter.poll(config, "task-1")).isInstanceOf(AiGatewayException.class).hasMessageContaining("状态未知");

            task.requestSnapshotJson = null;
            adapter.submit(config, model, task);
            assertThat(requestBody.get().at("/input/media").isMissingNode()).isTrue();
            task.firstFrameUrl = "https://cdn.example/first.png";
            task.lastFrameUrl = "https://cdn.example/last.png";
            adapter.submit(config, model, task);
            assertThat(requestBody.get().at("/input/media/0/type").asText()).isEqualTo("first_frame");
            assertThat(requestBody.get().at("/input/media/1/type").asText()).isEqualTo("last_frame");
        } finally {
            server.stop(0);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String method, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(method.equals(exchange.getRequestMethod()) ? 200 : 405, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
    }
}

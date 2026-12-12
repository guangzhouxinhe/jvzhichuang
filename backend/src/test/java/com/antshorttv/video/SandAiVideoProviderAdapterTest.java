package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.antshorttv.ai.AiModelEntity;
import com.antshorttv.ai.AiProviderConfigEntity;
import com.antshorttv.ai.AiSecretCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SandAiVideoProviderAdapterTest {
    @Test
    void submitsHttpsReferenceAndReadsTerminalResult() throws Exception {
        var mapper = new ObjectMapper();
        var codec = new AiSecretCodec("sand-test-secret");
        var submitted = new AtomicReference<com.fasterxml.jackson.databind.JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compatible/ark/api/v3/contents/generations/tasks", exchange -> {
            String body;
            if ("POST".equals(exchange.getRequestMethod())) {
                submitted.set(mapper.readTree(exchange.getRequestBody()));
                body = "{\"id\":\"123\"}";
            } else {
                body = exchange.getRequestURI().getPath().endsWith("/123")
                    ? "{\"status\":\"succeeded\",\"content\":{\"video_url\":\"https://cdn.example/video.mp4\"}}"
                    : "{\"status\":\"cancelled\"}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            var config = new AiProviderConfigEntity();
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/compatible/ark/api/v3");
            config.setApiKeyCipher(codec.encrypt("test-key"));
            var model = new AiModelEntity();
            model.setModelCode("magi-2");
            var task = new AiVideoTaskEntity();
            task.prompt = "Ocean waves";
            task.resolution = "1080p";
            task.requestSnapshotJson = """
                {"references":[{"providerAssetId":"old-ark-id","providerUrl":"https://cdn.example/image.png",
                "reference":{"mediaType":"IMAGE","providerRole":"reference_image"}}]}
                """;
            var adapter = new SandAiVideoProviderAdapter(codec, mapper);
            assertThat(adapter.submit(config, model, task, "submit").externalTaskId()).isEqualTo("123");
            assertThat(submitted.get().at("/content/1/image_url/url").asText()).isEqualTo("https://cdn.example/image.png");
            assertThat(adapter.poll(config, model, "123", "poll").response().videoUrl())
                .isEqualTo("https://cdn.example/video.mp4");
            assertThat(adapter.poll(config, model, "124", "poll").response().status()).isEqualTo("FAILED");
        } finally {
            server.stop(0);
        }
    }
}

package com.antshorttv.video;

import static org.junit.jupiter.api.Assertions.*;

import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiModelEntity;
import com.antshorttv.ai.AiProviderExecutionState;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class GptProtoVideoProviderAdapterTest {
    @Test
    void mapsThreeModelRequestsAndPollsExistingIdUntilResult() throws Exception {
        ObjectMapper json = new ObjectMapper();
        List<Request> requests = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getPath();
                requests.add(new Request(exchange.getRequestMethod(), path, exchange.getRequestHeaders().getFirst("Authorization"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                String data = path.contains("predictions")
                    ? requests.size() == 4 ? "{\"status\":\"running\",\"outputs\":[]}"
                        : "{\"status\":\"succeeded\",\"outputs\":[\"https://example.test/video.mp4\"]}"
                    : "{\"id\":\"test-123\",\"status\":\"created\",\"outputs\":[]}";
                byte[] body = ("{\"code\":200,\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var adapter = new GptProtoVideoProviderAdapter(json,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3/"), "local-test");
            var task = new AiVideoTaskEntity();
            task.prompt = "paper boat";
            task.durationSeconds = 5;
            task.aspectRatio = "16:9";
            task.resolution = "720p";
            task.generateAudio = true;
            assertEquals("test-123", adapter.submit(model(GptProtoVideoProviderAdapter.FAST), task).externalTaskId());
            assertEquals("test-123", adapter.submit(model(GptProtoVideoProviderAdapter.MINI), task).externalTaskId());
            task.resolution = "1080p";
            assertEquals("test-123", adapter.submit(model(GptProtoVideoProviderAdapter.HAPPY), task).externalTaskId());

            var fast = json.readTree(requests.get(0).body);
            var mini = json.readTree(requests.get(1).body);
            var happy = json.readTree(requests.get(2).body);
            assertEquals("/api/v3/doubao/" + GptProtoVideoProviderAdapter.FAST + "/text-to-video", requests.get(0).path);
            assertEquals("/api/v3/doubao/" + GptProtoVideoProviderAdapter.MINI + "/text-to-video", requests.get(1).path);
            assertEquals("/api/v3/alibaba/" + GptProtoVideoProviderAdapter.HAPPY + "/text-to-video", requests.get(2).path);
            assertEquals("16:9", fast.path("aspect_ratio").asText());
            assertFalse(fast.has("camera_fixed"));
            assertTrue(mini.path("camera_fixed").isBoolean());
            assertFalse(mini.path("camera_fixed").asBoolean());
            assertEquals("1080P", happy.path("resolution").asText());
            assertEquals("16:9", happy.path("ratio").asText());
            assertFalse(happy.has("aspect_ratio"));
            assertEquals("mp4", happy.path("output_format").asText());

            assertEquals(AiProviderExecutionState.ACCEPTED, adapter.poll("test-123").outcome());
            assertEquals("https://example.test/video.mp4", adapter.poll("test-123").response().videoUrl());
            assertTrue(requests.subList(0, 3).stream().allMatch(r -> "POST".equals(r.method)));
            assertTrue(requests.subList(3, 5).stream().allMatch(r ->
                "GET".equals(r.method) && "/api/v3/predictions/test-123/result".equals(r.path) && r.body.isEmpty()));
            assertTrue(requests.stream().allMatch(r -> "Bearer local-test".equals(r.auth)));

            task.firstFrameUrl = "https://example.test/reference.png";
            assertThrows(AiGatewayException.class, () -> adapter.submit(model(GptProtoVideoProviderAdapter.HAPPY), task));
            assertThrows(IOException.class, () -> adapter.poll("../unrelated"));
            assertEquals(5, requests.size());
        } finally {
            server.stop(0);
        }
    }

    private static AiModelEntity model(String code) {
        var model = new AiModelEntity();
        model.setModelCode(code);
        return model;
    }

    private record Request(String method, String path, String auth, String body) {}
}

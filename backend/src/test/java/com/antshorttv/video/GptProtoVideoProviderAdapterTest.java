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
    @Test void editBoundsAndRejectedPoll() throws Exception {
        assertThrows(AiGatewayException.class,()->GptProtoVideoProviderAdapter.editSeconds(new java.math.BigDecimal("3.4")));
        assertThrows(AiGatewayException.class,()->GptProtoVideoProviderAdapter.editSeconds(new java.math.BigDecimal("30.01")));
        for(int seconds:List.of(4,30))
            assertEquals(seconds,GptProtoVideoProviderAdapter.editSeconds(java.math.BigDecimal.valueOf(seconds)));
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            try(exchange) {
                var body="""
                    {"code":400,"data":{"id":"task1","status":"failed","outputs":[],"error":"video editing: video_url is 3.4 seconds"}}
                    """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var adapter=new GptProtoVideoProviderAdapter(new ObjectMapper(),URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/"),"test");
            var failed=adapter.poll("task1").response();
            assertEquals("FAILED",failed.status());
            assertTrue(failed.errorMessage().contains("4 至 30"));
            assertThrows(IOException.class,()->adapter.poll("different"));
        } finally {server.stop(0);}
    }
    @Test
    void requestsOssForAllVideoModelsAndPollsExistingIdUntilResult() throws Exception {
        ObjectMapper json = new ObjectMapper();
        List<Request> requests = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getPath();
                requests.add(new Request(exchange.getRequestMethod(), path, exchange.getRequestHeaders().getFirst("Authorization"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                String data = path.contains("predictions")
                    ? requests.size() == 5 ? "{\"status\":\"running\",\"outputs\":[]}"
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
            task.durationSeconds = 30;
            assertEquals("test-123", adapter.submit(model(GptProtoVideoProviderAdapter.SEEDANCE_25), task).externalTaskId());
            task.durationSeconds = 31;
            assertThrows(AiGatewayException.class, () -> adapter.submit(model(GptProtoVideoProviderAdapter.SEEDANCE_25), task));
            task.durationSeconds = 5;
            task.aspectRatio = "adaptive";
            assertThrows(AiGatewayException.class, () -> adapter.submit(model(GptProtoVideoProviderAdapter.SEEDANCE_25), task));
            task.aspectRatio = "16:9";

            var fast = json.readTree(requests.get(0).body);
            var mini = json.readTree(requests.get(1).body);
            var happy = json.readTree(requests.get(2).body);
            var seedance25 = json.readTree(requests.get(3).body);
            assertEquals("/api/v3/doubao/" + GptProtoVideoProviderAdapter.FAST + "/text-to-video", requests.get(0).path);
            assertEquals("/api/v3/doubao/" + GptProtoVideoProviderAdapter.MINI + "/text-to-video", requests.get(1).path);
            assertEquals("/api/v3/alibaba/" + GptProtoVideoProviderAdapter.HAPPY + "/text-to-video", requests.get(2).path);
            assertEquals("/api/v3/doubao/" + GptProtoVideoProviderAdapter.SEEDANCE_25 + "/text-to-video", requests.get(3).path);
            assertEquals("16:9", fast.path("aspect_ratio").asText());
            assertFalse(fast.has("camera_fixed"));
            assertTrue(mini.path("camera_fixed").isBoolean());
            assertFalse(mini.path("camera_fixed").asBoolean());
            assertEquals("1080P", happy.path("resolution").asText());
            assertEquals("16:9", happy.path("ratio").asText());
            assertFalse(happy.has("aspect_ratio"));
            assertEquals("mp4", happy.path("output_format").asText());
            assertEquals("1080p", seedance25.path("resolution").asText());
            assertEquals(30, seedance25.path("duration").asInt());
            assertEquals("16:9", seedance25.path("aspect_ratio").asText());
            assertFalse(seedance25.has("camera_fixed"));

            assertEquals(AiProviderExecutionState.ACCEPTED, adapter.poll("test-123").outcome());
            assertEquals("https://example.test/video.mp4", adapter.poll("test-123").response().videoUrl());
            assertTrue(requests.subList(0, 4).stream().allMatch(r -> "POST".equals(r.method)));
            assertTrue(requests.subList(4, 6).stream().allMatch(r ->
                "GET".equals(r.method) && "/api/v3/predictions/test-123/result".equals(r.path) && r.body.isEmpty()));
            assertTrue(requests.stream().allMatch(r -> "Bearer local-test".equals(r.auth)));

            task.firstFrameUrl = "https://example.test/reference.png";
            adapter.submit(model(GptProtoVideoProviderAdapter.HAPPY), task);
            assertTrue(requests.get(6).path.endsWith("/image-to-video"));
            adapter.submit(model(GptProtoVideoProviderAdapter.SEEDANCE_25), task);
            assertTrue(requests.get(7).path.endsWith("/image-to-video"));
            task.firstFrameUrl = null;
            task.requestSnapshotJson = """
                {"references":[
                    {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/asset.png"},
                    {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/scene.png"}
                ]}
                """;
            adapter.submit(model(GptProtoVideoProviderAdapter.SEEDANCE_25), task);
            assertTrue(requests.get(8).path.endsWith("/reference-to-video"));
            for (Request request : requests) {
                if ("POST".equals(request.method)) {
                    assertFalse(json.readTree(request.body).has("is_upload_media"), request.path);
                }
            }
            String twoImages = task.requestSnapshotJson;
            task.resolution = "480p";
            task.aspectRatio = "9:16";
            task.durationSeconds = 13;
            task.requestSnapshotJson = """
                {"references":[
                    {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/actor1.png"},
                    {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/actor2.png"},
                    {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/actor3.png"},
                    {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/scene.png"}
                ]}
                """;
            adapter.submit(model(GptProtoVideoProviderAdapter.STANDARD), task);
            var standard = json.readTree(requests.get(9).body);
            assertTrue(requests.get(9).path.endsWith("/reference-to-video"));
            assertTrue(standard.path("is_upload_media").booleanValue());
            assertEquals(4, standard.path("images").size());
            assertEquals("https://example.test/scene.png", standard.path("images").path(3).asText());
            task.resolution = "720p";
            for (String code : List.of(GptProtoVideoProviderAdapter.FAST, GptProtoVideoProviderAdapter.MINI)) {
                task.requestSnapshotJson = null;
                task.firstFrameUrl = "https://example.test/actor.png";
                adapter.submit(model(code), task);
                var single = json.readTree(requests.get(requests.size() - 1).body);
                assertTrue(single.path("is_upload_media").booleanValue());
                assertEquals(task.firstFrameUrl, single.path("image").asText());
                task.firstFrameUrl = null;
                task.requestSnapshotJson = twoImages;
                adapter.submit(model(code), task);
                var multi = json.readTree(requests.get(requests.size() - 1).body);
                assertTrue(multi.path("is_upload_media").booleanValue());
                assertEquals("https://example.test/asset.png", multi.path("images").path(0).asText());
                assertEquals("https://example.test/scene.png", multi.path("images").path(1).asText());
                task.requestSnapshotJson = """
                    {"references":[
                        {"reference":{"mediaType":"IMAGE"},"providerUrl":"https://example.test/actor.png"},
                        {"reference":{"mediaType":"AUDIO"},"providerUrl":"https://example.test/voice.mp3"}
                    ]}
                    """;
                adapter.submit(model(code), task);
                var mixed = json.readTree(requests.get(requests.size() - 1).body);
                assertTrue(mixed.path("is_upload_media").booleanValue());
                assertEquals("https://example.test/voice.mp3", mixed.path("audios").path(0).asText());
            }
            for (Request request : requests) {
                if ("POST".equals(request.method)) {
                    assertTrue(json.readTree(request.body).path("is_upload_oss").booleanValue(), request.path);
                }
            }
            assertThrows(IOException.class, () -> adapter.poll("../unrelated"));
            assertEquals(16, requests.size());
            task.requestSnapshotJson="""
                {"references":[{"reference":{"mediaType":"VIDEO"},"providerUrl":"https://example.test/clip.mp4","durationSeconds":8}]}
                """;
            task.lastFrameUrl=null;
            task.watermark=false;
            task.aspectRatio="adaptive";
            task.durationSeconds=8;
            task.resolution="480p";
            adapter.submit(model(GptProtoVideoProviderAdapter.SEEDANCE_25),task);
            var edit=json.readTree(requests.get(16).body);
            assertEquals(-1,edit.path("duration").asInt());
            assertEquals("adaptive",edit.path("aspect_ratio").asText());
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

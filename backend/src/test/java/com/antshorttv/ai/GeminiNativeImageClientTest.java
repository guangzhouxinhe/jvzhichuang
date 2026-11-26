package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class GeminiNativeImageClientTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"401,AI_AUTH_FAILED", "429,AI_RATE_LIMIT", "500,AI_PROVIDER_ERROR", "200,AI_RESPONSE_INVALID"})
    void rejectsErrorsAndEmptyImagesWithoutRetry(int status, String expected) throws Exception {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", e -> {
            calls.incrementAndGet(); e.getRequestBody().readAllBytes();
            byte[] bytes = "{\"candidates\":[]}".getBytes();
            e.sendResponseHeaders(status, bytes.length); e.getResponseBody().write(bytes); e.close();
        });
        server.start();
        try {
            var codec = new AiSecretCodec("test-secret"); var config = new AiProviderConfigEntity();
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort()); config.setApiKeyCipher(codec.encrypt("key"));
            var model = new AiModelEntity(); model.setModelCode("gemini-image");
            assertThatThrownBy(() -> new GeminiNativeImageClient(codec, new ObjectMapper()).generate(config, model,
                new AiImageRequest("test", null, null, null, 1, List.of()), "id", 5))
                .isInstanceOfSatisfying(AiGatewayException.class, e -> assertThat(e.getErrorCode().name()).isEqualTo(expected));
            assertThat(calls.get()).isEqualTo(1);
        } finally { server.stop(0); }
    }

    @Test
    void modelTestChecksNativeListWithoutGenerating() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var method = new AtomicReference<String>(); var path = new AtomicReference<String>();
        server.createContext("/", e -> {
            method.set(e.getRequestMethod()); path.set(e.getRequestURI().getPath());
            byte[] b = "{\"models\":[{\"name\":\"models/gemini-image\"}]}".getBytes();
            e.sendResponseHeaders(200, b.length); e.getResponseBody().write(b); e.close();
        }); server.start();
        try {
            var codec = new AiSecretCodec("test-secret"); var config = new AiProviderConfigEntity();
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/"); config.setApiKeyCipher(codec.encrypt("key"));
            var model = new AiModelEntity(); model.setModelCode("gemini-image");
            var client = new GeminiNativeImageClient(codec, new ObjectMapper()); client.testConnection(config, model);
            assertThat(method.get()).isEqualTo("GET"); assertThat(path.get()).isEqualTo("/v1beta/models");
            model.setModelCode("missing");
            assertThatThrownBy(() -> client.testConnection(config, model)).isInstanceOfSatisfying(AiGatewayException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(com.antshorttv.common.ErrorCode.AI_MODEL_NOT_FOUND));
        } finally { server.stop(0); }
    }

    @Test
    void adapterUsesNativeAuthenticationPayloadAndMixedImageResponse() throws Exception {
        var path = new AtomicReference<String>();
        var auth = new AtomicReference<String>();
        var body = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            auth.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            byte[] response = "{\"responseId\":\"native-1\",\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"done\"},{\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\"aGVsbG8=\"}}]}}]}".getBytes();
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            var codec = new AiSecretCodec("test-secret");
            var config = new AiProviderConfigEntity();
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            config.setApiKeyCipher(codec.encrypt("native-key"));
            var model = new AiModelEntity(); model.setModelCode("gemini-image");
            var provider = new AiProviderEntity(); provider.setCode("Gemini");
            var result = new GeminiAdapter(codec, new ObjectMapper()).image(provider, config, model,
                new AiImageRequest("blue circle", "letters", "1K", "1:1", 1, List.of("data:" + "image/png;base64,aGVsbG8=")), "stable-id");
            assertThat(path.get()).isEqualTo("/v1beta/models/gemini-image:generateContent");
            assertThat(auth.get()).isEqualTo("native-key");
            var payload = new ObjectMapper().readTree(body.get());
            assertThat(payload.path("contents").get(0).path("parts").get(0).path("text").asText()).contains("blue circle", "Avoid: letters");
            assertThat(payload.path("generationConfig").path("imageConfig").path("imageSize").asText()).isEqualTo("1K");
            assertThat(payload.path("contents").get(0).path("parts").get(1).path("inlineData").path("data").asText()).isEqualTo("aGVsbG8=");
            assertThat(result.imageUrls()).containsExactly("data:image/png;base64,aGVsbG8=");
            assertThat(result.providerRequestId()).isEqualTo("native-1");
        } finally { server.stop(0); }
    }
}

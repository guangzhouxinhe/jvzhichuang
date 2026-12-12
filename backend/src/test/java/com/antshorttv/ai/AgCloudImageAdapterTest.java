package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.antshorttv.common.ErrorCode;
import com.antshorttv.storage.ObjectStorageProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgCloudImageAdapterTest {
    private static final String IMAGE = "data:" + "image/png;base64,aGVsbG8=";
    private final ObjectMapper json = new ObjectMapper();
    private final AiSecretCodec codec = new AiSecretCodec("test-secret");
    private final AiProviderConfigEntity config = new AiProviderConfigEntity();
    private final AiModelEntity model = new AiModelEntity();
    private final List<Call> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            calls.add(new Call(method, exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("x-goog-api-key"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] response = ("GET".equals(method)
                ? "{\"data\":[{\"id\":\"gemini-3.1-flash-image\"}]}"
                : "{\"responseId\":\"ag-1\",\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"done\"},{\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\"aGVsbG8=\"}}]}}]}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/");
        config.setApiKeyCipher(codec.encrypt("ag-test-credential"));
        model.setModelCode("gemini-3.1-flash-image");
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void submitsGeminiPayloadWithBearerAndParsesInlineImage() throws Exception {
        var provider = new AiProviderEntity();
        provider.setCode("AGCloud");
        AiProviderAdapter adapter = new AgCloudImageAdapter(codec, json, new ObjectStorageProperties());
        var result = adapter.image(provider, config, model,
            new AiImageRequest("blue circle", null, "2K", "1:1", 1, List.of(IMAGE)), "test-id");

        assertThat(adapter.providerCode()).isEqualTo("AGCloud");
        assertThat(calls).hasSize(1);
        var call = calls.get(0);
        assertThat(call.method()).isEqualTo("POST");
        assertThat(call.path()).isEqualTo("/v1beta/models/gemini-3.1-flash-image:generateContent");
        assertThat(call.bearer()).isEqualTo("Bearer ag-test-credential");
        assertThat(call.googleKey()).isNull();
        var payload = json.readTree(call.body());
        assertThat(payload.at("/contents/0/parts/0/text").asText()).isEqualTo("blue circle");
        assertThat(payload.at("/contents/0/parts/1/inlineData/data").asText()).isEqualTo("aGVsbG8=");
        assertThat(payload.at("/generationConfig/imageConfig/imageSize").asText()).isEqualTo("2K");
        assertThat(result.imageUrls()).containsExactly(IMAGE);
        assertThat(result.providerRequestId()).isEqualTo("ag-1");
        assertThat(result.metadata()).containsEntry("provider", "AGCloud");
    }

    @Test
    void rejectsReferencesOutsideConfiguredObjectStorageBeforeFetching() {
        var adapter = new AgCloudImageAdapter(codec, json, new ObjectStorageProperties());
        var request = new AiImageRequest("blue circle", null, null, null, 1,
            List.of(config.getBaseUrl() + "private-image"));

        assertThatThrownBy(() -> adapter.image(new AiProviderEntity(), config, model, request))
            .isInstanceOfSatisfying(AiGatewayException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThat(calls).isEmpty();
    }

    @Test
    void checksOnlyTheReadOnlyModelCatalogAndRejectsMissingModel() {
        var client = new GeminiNativeImageClient(codec, json, "AGCloud");
        client.testConnection(config, model);
        model.setModelCode("not-in-catalog");
        assertThatThrownBy(() -> client.testConnection(config, model)).isInstanceOfSatisfying(
            AiGatewayException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_MODEL_NOT_FOUND));

        assertThat(new ArrayList<>(calls)).containsExactly(
            new Call("GET", "/v1/models", "Bearer ag-test-credential", null, ""),
            new Call("GET", "/v1/models", "Bearer ag-test-credential", null, ""));
    }

    private record Call(String method, String path, String bearer, String googleKey, String body) {}
}

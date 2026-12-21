package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GptProtoTextAdapterTest {
    @ParameterizedTest
    @ValueSource(strings = {"gpt-6.3-astra", "gpt-6.2-sol"})
    void continuesToolCallWithEncryptedReasoningAndReturnsFinalText(String code) throws Exception {
        var json = new ObjectMapper();
        var codec = new AiSecretCodec("test-ai-secret-key");
        var adapter = new GptProtoTextAdapter(codec, json);
        var provider = new AiProviderEntity();
        provider.setCode(adapter.providerCode());
        var model = new AiModelEntity();
        model.setModelCode(code);
        model.setConfigJson("{\"reasoningEffort\":\"low\"}");
        var config = new AiProviderConfigEntity();
        config.setApiKeyCipher(codec.encrypt("test-key"));
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            requests.add(json.readTree(exchange.getRequestBody()));
            String result = requests.size() == 1 ? """
                {"status":"completed","output":[
                  {"type":"reasoning","id":"rs_1","encrypted_content":"opaque-test-data","summary":[]},
                  {"type":"function_call","call_id":"call_1","name":"read_title","arguments":"{}"}]}
                """ : """
                {"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Title"}]}],
                 "usage":{"input_tokens":31,"output_tokens":2,"total_tokens":33}}
                """;
            byte[] data = result.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        server.start();
        try {
            config.setBaseUrl("http://127.0.0.1:%d/v1".formatted(server.getAddress().getPort()));
            var user = AiChatMessage.user("Read the title");
            var tool = new AiToolDefinition("read_title", "Read title", Map.of("type", "object"));
            var first = adapter.text(provider, config, model, new AiTextRequest(null, null, null, 4096,
                null, false, null, 5, 0, List.of(user), List.of(tool)));
            assertThat(first.toolCalls()).hasSize(1);
            assertThat(json.writeValueAsString(first.toolCalls())).doesNotContain("opaque-test-data");
            var next = List.of(user, AiChatMessage.assistantToolCalls(first.toolCalls()),
                AiChatMessage.toolResult(first.toolCalls().get(0).id(), "Title"));
            var result = adapter.text(provider, config, model, new AiTextRequest(null, null, null, 4096,
                null, false, null, 5, 0, next, List.of()));

            assertThat(requests).hasSize(2);
            assertThat(requests.get(0).at("/tools/0/name").asText()).isEqualTo("read_title");
            assertThat(requests.get(0).at("/include/0").asText()).isEqualTo("reasoning.encrypted_content");
            assertThat(requests.get(0).path("store").asBoolean(true)).isFalse();
            assertThat(requests.get(0).at("/reasoning/effort").asText()).isEqualTo("low");
            assertThat(requests.get(1).path("model").asText()).isEqualTo(code);
            assertThat(requests.get(1).path("max_output_tokens").asInt()).isEqualTo(4096);
            var input = requests.get(1).path("input");
            assertThat(input.at("/1/encrypted_content").asText()).isEqualTo("opaque-test-data");
            assertThat(input.at("/2/call_id").asText()).isEqualTo("call_1");
            assertThat(input.at("/3/type").asText()).isEqualTo("function_call_output");
            assertThat(input.at("/3/call_id").asText()).isEqualTo("call_1");
            assertThat(input.at("/3/output").asText()).isEqualTo("Title");
            assertThat(result.content()).isEqualTo("Title");
            assertThat(result.totalTokens()).isEqualTo(33);
        } finally {
            server.stop(0);
        }
    }
}

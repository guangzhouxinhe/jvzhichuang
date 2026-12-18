package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class GptProtoTextAdapter extends AbstractCompatibleProviderAdapter {
    public GptProtoTextAdapter(AiSecretCodec aiSecretCodec, ObjectMapper objectMapper) {
        super(aiSecretCodec, objectMapper);
    }

    @Override
    public String providerCode() {
        return "GPTPROTO_TEXT";
    }

    @Override
    protected AiTextResponse invokeText(AiProviderEntity provider, AiProviderConfigEntity config,
        AiModelEntity model, AiTextRequest request, String apiKey, String key, long started
    ) throws Exception {
        if (!"gpt-6.2-sol".equalsIgnoreCase(model.getModelCode()) || (request.tools().isEmpty()
            && request.messages().stream().noneMatch(m -> m.role() == AiChatRole.TOOL || !m.toolCalls().isEmpty()))) {
            return super.invokeText(provider, config, model, request, apiKey, key, started);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model.getModelCode());
        payload.put("store", false);
        payload.put("include", List.of("reasoning.encrypted_content"));
        payload.put("input", request.messages().isEmpty() ? legacyMessages(request) : input(request.messages()));
        if (!request.tools().isEmpty()) {
            payload.put("tools", request.tools().stream().map(tool -> Map.of(
                "type", "function", "name", tool.code(), "description", tool.description(),
                "parameters", tool.inputSchema(), "strict", false)).toList());
        }
        if (request.maxTokens() != null) payload.put("max_output_tokens", request.maxTokens());
        configuredReasoningEffort(model).ifPresent(effort -> payload.put("reasoning", Map.of("effort", effort)));
        if (Boolean.TRUE.equals(request.jsonMode())) {
            payload.put("text", Map.of("format", Map.of("type", "json_object")));
        }
        JsonNode root = postJsonWithRetry(config, endpoint(config, "/responses"), payload, apiKey,
            request.timeoutSeconds(), request.retryCount(), key);
        return response(root, started);
    }

    private List<Object> input(List<AiChatMessage> messages) {
        List<Object> items = new ArrayList<>();
        for (AiChatMessage message : messages) {
            if (message.role() == AiChatRole.TOOL) {
                items.add(Map.of("type", "function_call_output", "call_id", message.toolCallId(),
                    "output", message.content() == null ? "" : message.content()));
                continue;
            }
            if (message.content() != null) {
                items.add(Map.of("role", message.role().name().toLowerCase(Locale.ROOT), "content", message.content()));
            }
            for (AiToolCall call : message.toolCalls()) {
                items.addAll(call.encryptedContext());
                items.add(Map.of("type", "function_call", "call_id", call.id(),
                    "name", call.code(), "arguments", call.argumentsJson()));
            }
        }
        return items;
    }

    private AiTextResponse response(JsonNode root, long started) {
        String status = root.path("status").asText("");
        if (!root.path("output").isArray() || root.hasNonNull("error")
            || !List.of("", "completed", "incomplete").contains(status)) {
            throw new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, "Invalid GPTProto Responses result.");
        }
        List<AiToolCall> calls = new ArrayList<>();
        List<JsonNode> context = new ArrayList<>();
        StringBuilder content = new StringBuilder();
        for (JsonNode item : root.path("output")) {
            switch (item.path("type").asText()) {
                case "reasoning" -> {
                    // Stateless continuation: keep encrypted items in memory, never in tool logs.
                    if (!item.path("encrypted_content").asText("").isBlank()) context.add(item);
                }
                case "function_call" -> {
                    String id = item.path("call_id").asText("");
                    String name = item.path("name").asText("");
                    if (id.isBlank() || name.isBlank() || !item.path("arguments").isTextual()) {
                        throw new AiGatewayException(ErrorCode.AI_RESPONSE_INVALID, "Invalid GPTProto function call.");
                    }
                    calls.add(new AiToolCall(id, name, item.path("arguments").asText(), context));
                    context.clear();
                }
                case "message" -> {
                    for (JsonNode part : item.path("content")) {
                        if ("output_text".equals(part.path("type").asText())) content.append(part.path("text").asText(""));
                    }
                }
            }
        }
        boolean truncated = "incomplete".equals(status);
        if (truncated) calls.clear();
        JsonNode usage = root.path("usage");
        JsonNode details = usage.path("input_tokens_details");
        return new AiTextResponse(content.isEmpty() ? null : content.toString(), root.path("id").asText(null),
            nullableInt(usage, "input_tokens"), nullableInt(usage, "output_tokens"), nullableInt(usage, "total_tokens"),
            elapsed(started), Map.of("provider", providerCode()), truncated ? "length" : calls.isEmpty() ? "stop" : "tool_calls",
            truncated, calls, nullableInt(details, "cached_tokens"), nullableInt(details, "cache_write_tokens"));
    }
}

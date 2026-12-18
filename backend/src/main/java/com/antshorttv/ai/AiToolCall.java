package com.antshorttv.ai;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

public record AiToolCall(String id, String code, String argumentsJson,
                         @JsonIgnore List<JsonNode> encryptedContext) {
    public AiToolCall(String id, String code, String argumentsJson) {
        this(id, code, argumentsJson, List.of());
    }

    public AiToolCall {
        encryptedContext = encryptedContext == null ? List.of() : List.copyOf(encryptedContext);
    }
}

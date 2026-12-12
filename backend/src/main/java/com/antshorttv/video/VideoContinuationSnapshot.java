package com.antshorttv.video;

import com.antshorttv.ai.AiModelEntity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class VideoContinuationSnapshot {
    private final ObjectMapper json;
    private final VideoContinuationReferences references;
    private final SeedanceVideoRequestValidator validator;

    VideoContinuationSnapshot(ObjectMapper json, VideoContinuationReferences references,
        SeedanceVideoRequestValidator validator) {
        this.json = json;
        this.references = references;
        this.validator = validator;
    }

    ObjectNode bind(Long tenantId, Long projectId, Long storyboardId, AiModelEntity model, JsonNode base,
        VideoContinuationSettingsService.Settings configuration) {
        if (!(base instanceof ObjectNode) || model == null || model.getId() == null
            || base.path("modelId").asLong() != model.getId() || base.has("continuation")
            || !base.path("references").isArray() || !base.path("compiledPrompt").isTextual())
            throw new IllegalArgumentException("Invalid continuation base snapshot");
        List<VideoTaskReferenceResolver.ResolvedReference> frozen = json.convertValue(base.path("references"),
            new TypeReference<List<VideoTaskReferenceResolver.ResolvedReference>>() {});
        var augmentation = references.append(tenantId, projectId, storyboardId, frozen, configuration);
        var unique = new java.util.LinkedHashMap<List<Object>, VideoTaskReferenceResolver.ResolvedReference>();
        for (var value : augmentation.references()) {
            var reference = value.reference();
            List<Object> identity = java.util.Arrays.asList(reference.mediaType(), reference.sourceType(),
                reference.sourceId(), reference.variantId());
            if ("CONTINUATION".equals(reference.bindingRole())) unique.put(identity, value);
            else unique.putIfAbsent(identity, value);
        }
        var selected = List.copyOf(unique.values());
        // Frozen prompt labels must never be invalidated by silently dropping existing media.
        validator.validate(model, base.path("duration").asInt(), base.path("resolution").asText(), selected);
        ObjectNode result = base.deepCopy();
        result.set("references", json.valueToTree(selected));
        result.put("compiledPrompt", augmentation.prompt(base.path("compiledPrompt").asText(), selected));
        result.put("textOnly", selected.isEmpty());
        if (augmentation.clip() != null) result.set("continuation", json.valueToTree(augmentation.clip()));
        return result;
    }
}

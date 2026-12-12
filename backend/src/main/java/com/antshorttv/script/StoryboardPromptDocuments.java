package com.antshorttv.script;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class StoryboardPromptDocuments {
    private static final Set<String> MEDIA_TYPES = Set.of("IMAGE", "VIDEO", "AUDIO");

    private StoryboardPromptDocuments() {
    }

    static JsonNode synchronizePlan(JsonNode document, JsonNode plan) {
        if (document == null || document.path("version").asInt() != 3) return plan;
        validate(document);
        ObjectNode result = plan != null && plan.isObject()
            ? plan.deepCopy() : JsonNodeFactory.instance.objectNode();
        var boundShots = new HashSet<String>();
        for (JsonNode node : document.path("nodes")) {
            if (node.hasNonNull("shotId")) boundShots.add(node.path("shotId").asText());
        }
        var shots = new LinkedHashMap<String, ObjectNode>();
        for (JsonNode old : result.path("shots")) {
            ObjectNode shot = old.deepCopy();
            String id = shot.path("shotId").asText("");
            String legacyId = "legacy:" + shots.size();
            if (id.isBlank() && boundShots.contains(legacyId)) {
                id = legacyId;
                shot.put("shotId", id);
            }
            if (!id.isBlank()) shot.remove(List.of("durationSeconds", "dialogue", "narration", "innerOs", "soundSegments", "soundSegmentIds"));
            // Legacy shots have no stable identity: preserve their action, never guess a tool binding.
            shots.put(id.isBlank() ? legacyId : id, shot);
        }
        for (JsonNode node : document.path("nodes")) {
            String type = node.path("type").asText();
            if (!"duration".equals(type) && !"dialogue".equals(type)) continue;
            String id = node.path("shotId").asText();
            ObjectNode shot = shots.computeIfAbsent(id, key -> JsonNodeFactory.instance.objectNode()
                .put("shotId", key).put("shotNo", shots.size() + 1));
            if ("duration".equals(type)) {
                shot.set("durationSeconds", node.path("seconds"));
            } else {
                String field = switch (node.path("kind").asText()) {
                    case "NARRATION" -> "narration";
                    case "INNER_OS" -> "innerOs";
                    default -> "dialogue";
                };
                shot.put(field, shot.has(field) ? shot.path(field).asText() + "\n" + node.path("text").asText()
                    : node.path("text").asText());
                shot.withArray("soundSegments").add(node.deepCopy());
                if (node.hasNonNull("sourceSegmentId")) shot.withArray("soundSegmentIds").add(node.path("sourceSegmentId").asText());
            }
        }
        var array = result.putArray("shots");
        shots.values().forEach(array::add);
        result.put("durationSeconds", shots.values().stream()
            .filter(shot -> shot.path("durationSeconds").isNumber())
            .map(shot -> shot.path("durationSeconds").decimalValue())
            .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));
        return result;
    }

    static void validate(JsonNode document) {
        if (document == null || document.isNull()) {
            return;
        }
        int version = document.path("version").asInt(-1);
        if (!document.isObject() || !document.path("version").isIntegralNumber() || (version != 2 && version != 3)) {
            throw invalid("分镜提示词仅支持 version 2 或 3。");
        }
        JsonNode nodes = document.path("nodes");
        if (!nodes.isArray() || nodes.isEmpty()) {
            throw invalid("分镜提示词节点不能为空。");
        }
        Set<String> timedShots = new HashSet<>();
        var speakerVoices = new LinkedHashMap<Long, List<String>>();
        for (JsonNode node : nodes) {
            String type = node.path("type").asText("");
            if (version == 3 && ("duration".equals(type) || "dialogue".equals(type) || "voice".equals(type))) {
                if (!"voice".equals(type) && (!node.path("shotId").isTextual() || node.path("shotId").asText().isBlank())) {
                    throw invalid("镜头标签缺少镜头标识。");
                }
                if ("duration".equals(type)) {
                    if (!timedShots.add(node.path("shotId").asText())) throw invalid("同一镜头的时长标签重复。");
                    if (!node.path("seconds").isNumber() || !Double.isFinite(node.path("seconds").asDouble())
                        || node.path("seconds").decimalValue().signum() <= 0) {
                        throw invalid("镜头时长必须为正数。");
                    }
                } else {
                    if ("dialogue".equals(type) && (!Set.of("DIALOGUE", "NARRATION", "INNER_OS").contains(node.path("kind").asText())
                        || !node.path("text").isTextual() || node.path("text").asText().isBlank())) {
                        throw invalid("台词内容或类型不正确。");
                    }
                    if ("voice".equals(type) && !node.hasNonNull("speakerId")) throw invalid("请选择音色对应的说话角色。");
                    if (node.hasNonNull("speakerId") && (!node.path("speakerId").isIntegralNumber()
                        || node.path("speakerId").asLong() <= 0 || !node.path("speakerName").isTextual()
                        || node.path("speakerName").asText().isBlank())) {
                        throw invalid("台词角色不正确。");
                    }
                    String voiceMode = node.path("voiceMode").asText("INHERIT");
                    if (!Set.of("INHERIT", "NONE", "EXPLICIT").contains(voiceMode)) throw invalid("台词音色模式不正确。");
                    if (!"INHERIT".equals(voiceMode) && !node.hasNonNull("speakerId")) throw invalid("请选择音色对应的说话角色。");
                    if ("EXPLICIT".equals(voiceMode)) {
                        JsonNode voice = node.path("voice");
                        if (!voice.path("sourceProjectId").isIntegralNumber() || voice.path("sourceProjectId").asLong() <= 0
                            || !voice.path("resourceId").isIntegralNumber() || voice.path("resourceId").asLong() <= 0
                            || !Set.of("PROJECT_AUDIO_ASSET", "AI_VOICE_RESULT", "SYSTEM_AUDIO_ASSET").contains(voice.path("resourceType").asText())) {
                            throw invalid("台词音色引用不正确。");
                        }
                    } else if (node.hasNonNull("voice")) throw invalid("非指定音色模式不能携带音色资源。");
                    if (!"INHERIT".equals(voiceMode)) {
                        JsonNode voice = node.path("voice");
                        var identity = List.of(voiceMode, voice.path("sourceProjectId").asText(),
                            voice.path("resourceType").asText(), voice.path("resourceId").asText());
                        var previous = speakerVoices.putIfAbsent(node.path("speakerId").asLong(), identity);
                        if (previous != null && !previous.equals(identity)) {
                            throw invalid("同一角色的台词音色设置冲突，请统一后保存。");
                        }
                    }
                }
                continue;
            }
            if ("text".equals(type)) {
                if (!node.path("text").isTextual()) {
                    throw invalid("分镜提示词文本节点不正确。");
                }
                continue;
            }
            if (!"mention".equals(type)
                || !MEDIA_TYPES.contains(node.path("mediaType").asText(""))
                || node.path("sourceType").asText("").isBlank()
                || node.path("sourceId").asLong(0) <= 0
                || node.path("displayName").asText("").isBlank()) {
                throw invalid("分镜提示词素材引用不正确。");
            }
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }
}

package com.antshorttv.script;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.workflowagent.tool.ToolExecutionContext;
import com.antshorttv.workflowagent.tool.EpisodeAssetsPayloadNormalizer;
import com.antshorttv.workflowagent.tool.ScreenplayToolConfiguration;
import com.antshorttv.workflowagent.tool.WorkflowToolValidationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;

@Service
public class EpisodeAssetPersistenceService {
    @Autowired private AssetExtractionCoordination coordination;
    private static final Map<String, String> TABLES = Map.of(
        "CHARACTER", "character_asset", "SCENE", "scene_asset", "PROP", "prop_asset");
    private static final Map<String, String> PREFIXES = Map.of(
        "CHARACTER", "c_", "SCENE", "s_", "PROP", "p_");
    private static final List<String> CHARACTER_PROMPT_FIELDS = List.of(
        "时代基底", "国家/朝代", "人种", "类型基底", "脸型", "发型", "耳饰",
        "身材", "头身比", "上身着装", "下身着装", "鞋子", "性别", "年龄");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AutoStoryboardEventRepository autoStoryboardEvents;

    @Autowired
    public EpisodeAssetPersistenceService(
        JdbcTemplate jdbc,
        ObjectMapper json,
        AutoStoryboardEventRepository autoStoryboardEvents
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.autoStoryboardEvents = autoStoryboardEvents;
    }

    public EpisodeAssetPersistenceService(JdbcTemplate jdbc, ObjectMapper json) {
        this(jdbc, json, new AutoStoryboardEventRepository(jdbc));
    }

    @Transactional
    public JsonNode save(ToolExecutionContext context, JsonNode payload) {
        if(coordination!=null && context.executionId()!=null) coordination.requireOwned(context);
        if(context.executionId()!=null) requireCurrentScriptVersion(context);
        ReadEpisode read = requireReadEpisode(context);
        payload = EpisodeAssetsPayloadNormalizer.prepare(payload,
            new ScreenplayToolConfiguration().episodeAssetsInput(json), read.content());
        AssetRecognitionScope scope = scope(context);
        AssetPromptPolicy promptPolicy = promptPolicy(context);
        validateScopePayload(payload, scope);
        validateAiCharacterPrompts(context, payload.path("characters"));
        inspectIdentityConflicts(context, payload);
        Map<String, ResolvedAsset> characters = resolveIdentities(
            context, read.content(), "CHARACTER", payload.path("characters"), promptPolicy);
        Map<String, ResolvedAsset> scenes = resolveIdentities(
            context, read.content(), "SCENE", payload.path("scenes"), promptPolicy);
        Map<String, ResolvedAsset> props = resolveIdentities(
            context, read.content(), "PROP", payload.path("props"), promptPolicy);
        validatePropOwners(payload.path("props"), characters);
        List<String> preferredErrors = new ArrayList<>();
        collectResolvedPreferredErrors(payload.path("characterLooks"), "characterLooks",
            "characterLocalKey", characters, preferredErrors);
        collectResolvedPreferredErrors(payload.path("propVariants"), "propVariants",
            "propLocalKey", props, preferredErrors);
        collectResolvedPreferredErrors(payload.path("sceneVariants"), "sceneVariants",
            "sceneLocalKey", scenes, preferredErrors);
        if (!preferredErrors.isEmpty()) throw WorkflowToolValidationException.aggregate(preferredErrors);

        if ("complete".equals(context.runState().get("assetPromptContract", String.class))) {
            // Reserve the canonical primary before adding explicit looks/states.
            for (var group : List.of(characters, scenes, props)) for (var asset : group.values()) {
                Integer count = jdbc.queryForObject("select count(*) from asset_visual_variant where tenant_id=? and project_id=? and asset_type=? and asset_id=? and deleted_at is null", Integer.class,
                    context.tenantId(), context.projectId(), asset.type(), asset.id());
                if (count != null && count == 0) insertVariant(context, asset.type(), asset.id(), defaultVariantName(asset.type()), null, null);
            }
        }
        List<Binding> bindings = new ArrayList<>();
        bindExplicitVariants(context, read.content(), "CHARACTER", "characterLocalKey",
            payload.path("characterLooks"), characters, bindings, promptPolicy);
        bindExplicitVariants(context, read.content(), "PROP", "propLocalKey",
            payload.path("propVariants"), props, bindings, promptPolicy);
        bindExplicitVariants(context, read.content(), "SCENE", "sceneLocalKey",
            payload.path("sceneVariants"), scenes, bindings, promptPolicy);
        addDefaultBindings(context, "CHARACTER", characters, bindings);
        addDefaultBindings(context, "SCENE", scenes, bindings);
        addDefaultBindings(context, "PROP", props, bindings);
        applySceneUsage(payload.path("scenes"), scenes, bindings, read.content());
        enforcePreferred(bindings);
        replaceBindings(context, bindings, scope);

        ObjectNode counts = json.createObjectNode();
        counts.put("characters", characters.size());
        counts.put("characterLooks", payload.path("characterLooks").size());
        counts.put("scenes", scenes.size());
        counts.put("props", props.size());
        counts.put("propVariants", payload.path("propVariants").size());
        counts.put("sceneVariants", payload.path("sceneVariants").size());
        ObjectNode diagnostic = json.createObjectNode();
        diagnostic.set("counts", counts.deepCopy());
        diagnostic.put("bindingCount", bindings.size());
        long analysisId = upsertCoverage(context, payload.path("schemaVersion").asInt(),
            read.fingerprint(), diagnostic);
        recordAutoStoryboard(context, read, analysisId);
        EpisodeFanoutCommitEvidence.record(jdbc, context, read.fingerprint());
        recordScopedCommit(context,read.fingerprint());

        ObjectNode result = json.createObjectNode();
        result.put("saved", true);
        result.put("analysisId", analysisId);
        result.put("episodeKey", read.episodeKey());
        result.put("contentFingerprint", read.fingerprint());
        result.set("counts", counts);
        return result;
    }

    private void requireCurrentScriptVersion(ToolExecutionContext c) {
        List<Long> versions=jdbc.queryForList("select current_version_id from script where id=? and tenant_id=? and project_id=? and deleted_at is null for update",
            Long.class,c.scriptId(),c.tenantId(),c.projectId());
        List<Long> expected=jdbc.queryForList("""
            select case when e.business_type='SCRIPT_AI_OPERATION' then o.script_version_id else t.script_version_id end
            from ai_execution_task e
            left join script_ai_operation o on e.business_type='SCRIPT_AI_OPERATION' and o.id=e.business_id and o.execution_id=e.id
            left join script_analysis_task t on e.business_type='SCRIPT_ANALYSIS_TASK' and t.id=e.business_id and t.execution_id=e.id
            where e.id=?
            """,Long.class,c.executionId());
        if(versions.size()!=1 || expected.size()!=1 || expected.get(0)==null
            || !java.util.Objects.equals(versions.get(0),expected.get(0)))
            throw new BusinessException(ErrorCode.ANALYSIS_EPISODE_SNAPSHOT_CHANGED,"剧本版本已变化，不能保存旧版本资产。");
    }

    private void recordScopedCommit(ToolExecutionContext c,String fingerprint) {
        if(c.executionId()==null) return;
        List<Long> snapshots=jdbc.queryForList("""
            select s.id from scoped_asset_reextraction_snapshot s
            join script_ai_operation o on o.id=s.operation_id
            join ai_execution_task e on e.id=o.execution_id and e.business_id=o.id
            where e.id=? and e.business_type='SCRIPT_AI_OPERATION'
              and o.operation_type='SCOPED_ASSET_REEXTRACTION' and o.id=?
              and s.tenant_id=? and s.project_id=? and s.script_id=?
            """,Long.class,c.executionId(),c.taskId(),c.tenantId(),c.projectId(),c.scriptId());
        if(snapshots.isEmpty())return;
        int changed=jdbc.update("""
            update scoped_asset_reextraction_unit set child_run_id=?,updated_at=now()
            where snapshot_id=? and episode_id=? and content_fingerprint=? and status='RUNNING'
            """,c.agentRunId(),snapshots.get(0),c.episodeId(),fingerprint);
        if(changed!=1)throw new BusinessException(ErrorCode.ANALYSIS_EPISODE_SNAPSHOT_CHANGED,
            "资产重提取单元或源内容已变化，正式保存已回滚。");
    }

    private void recordAutoStoryboard(
        ToolExecutionContext context,
        ReadEpisode read,
        long analysisId
    ) {
        if (context.taskId() == null) return;
        Integer eligible = jdbc.queryForObject("""
            select count(*) from script_analysis_task task
              join ai_execution_task execution on execution.id = task.execution_id
             where task.id=? and task.tenant_id=? and task.project_id=? and task.script_id=?
               and execution.id=? and execution.business_type='SCRIPT_ANALYSIS_TASK'
               and execution.business_id=task.id
            """, Integer.class, context.taskId(), context.tenantId(), context.projectId(), context.scriptId(),
            context.executionId());
        if (eligible == null || eligible != 1) return;
        List<Long> snapshots = jdbc.queryForList("""
            select id from episode_prompt_context_snapshot
             where tenant_id=? and project_id=? and script_id=? and episode_id=?
               and source_fingerprint=? order by id desc limit 1
            """, Long.class, context.tenantId(), context.projectId(), context.scriptId(),
            context.episodeId(), read.fingerprint());
        autoStoryboardEvents.recordPending(new AutoStoryboardEventRepository.Draft(
            context.tenantId(), context.projectId(), context.scriptId(), context.episodeId(),
            read.episodeKey(), read.fingerprint(), analysisId,
            snapshots.isEmpty() ? null : snapshots.get(0), context.userId()));
    }

    public boolean hasCoverage(Long tenantId, Long scriptId, Long episodeId, Long runId) {
        Integer count = jdbc.queryForObject("""
            select count(*) from script_episode_asset_analysis
             where tenant_id = ? and script_id = ? and episode_id = ? and generated_by_run_id = ?
            """, Integer.class, tenantId, scriptId, episodeId, runId);
        return count != null && count == 1;
    }

    private ReadEpisode requireReadEpisode(ToolExecutionContext context) {
        Long readEpisodeId;
        String expectedFingerprint;
        String expectedContentHash;
        try {
            readEpisodeId = context.runState().require("currentEpisodeId", Long.class);
            expectedFingerprint = context.runState().require("currentEpisodeFingerprint", String.class);
            expectedContentHash = context.runState().require("currentEpisodeContentHash", String.class);
        } catch (IllegalStateException exception) {
            throw new BusinessException(ErrorCode.REQUIRED_TOOL_NOT_CALLED,
                "保存资产前必须先读取当前剧集。");
        }
        if (!readEpisodeId.equals(context.episodeId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "读取剧集与保存作用域不一致。");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select stable_key, content, content_fingerprint from script_episode
             where id = ? and tenant_id = ? and project_id = ? and script_id = ?
               and status = 'ACTIVE' and retired_at is null for update
            """, context.episodeId(), context.tenantId(), context.projectId(), context.scriptId());
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "当前正式剧集不存在或已退役。");
        }
        Map<String, Object> row = rows.get(0);
        String content = String.valueOf(row.getOrDefault("content", ""));
        String fingerprint = String.valueOf(row.get("content_fingerprint"));
        if (!expectedFingerprint.equals(fingerprint) || !expectedContentHash.equals(sha256(content))) {
            throw new BusinessException(ErrorCode.EPISODE_CONTENT_CHANGED,
                "剧集在资产识别过程中发生变化，请重新读取后再分析。");
        }
        return new ReadEpisode(String.valueOf(row.get("stable_key")), content, fingerprint);
    }

    private Map<String, ResolvedAsset> resolveIdentities(
        ToolExecutionContext context, String content, String type, JsonNode items, AssetPromptPolicy promptPolicy
    ) {
        Map<String, ResolvedAsset> resolved = new LinkedHashMap<>();
        Set<String> localKeys = new HashSet<>();
        for (JsonNode item : items) {
            String localKey = item.path("localKey").asText();
            if (!localKeys.add(localKey)) {
                invalid("运行内资产 key 重复：" + localKey);
            }
            requireEvidence(content, item.path("evidence").asText(), "资产 " + localKey);
            ArrayNode aliases = (ArrayNode) item.path("aliases");
            for (JsonNode alias : aliases) {
                requireEvidence(content, alias.path("evidence").asText(), "别名 " + alias.path("name").asText());
            }
            ResolvedAsset asset = resolveIdentity(context, type, item, promptPolicy);
            resolved.put(localKey, asset);
        }
        return resolved;
    }

    private ResolvedAsset resolveIdentity(
        ToolExecutionContext context, String type, JsonNode item, AssetPromptPolicy promptPolicy
    ) {
        String name = item.path("name").asText().trim();
        String normalized = AssetIdentityNormalizer.normalize(name);
        if (normalized.isBlank()) invalid("资产规范名不能为空。");
        String trustedKey = item.path("assetKey").isTextual() ? item.path("assetKey").asText() : null;
        if (item.path("deferIdentity").asBoolean() && trustedKey != null && !trustedKey.isBlank())
            invalid("deferIdentity 与 assetKey 不能同时指定。");
        if (trustedKey != null && !trustedKey.isBlank()) {
            long id = parseOpaqueKey(trustedKey, PREFIXES.get(type));
            List<Map<String, Object>> rows = findById(context, type, id);
            if (rows.size() != 1) invalid("资产 key 不属于当前剧本或类型不匹配。");
            JsonNode resolution = metadata(rows.get(0).get("content_json")).path("identityResolution");
            if ("PENDING_NORMALIZATION".equals(resolution.path("status").asText())
                && (resolution.path("episodeId").asLong() != context.episodeId()
                    || !resolution.path("contentFingerprint").asText().equals(context.runState().require("currentEpisodeFingerprint", String.class))))
                invalid("候选资产身份尚待全剧归一，不能跨集复用；请清空assetKey并使用deferIdentity独立保存。");
            requirePromptIfMissing(item, promptIsEmpty(rows.get(0).get("prompt")) || promptPolicy == AssetPromptPolicy.REGENERATE_ALL);
            updateMetadata(context, type, id, item, normalized, false);
            writeAssetPrompt(context, type, id, item, promptPolicy);
            return new ResolvedAsset(id, item.path("localKey").asText(), type);
        }

        lockIdentity(context, type, normalized);
        String pendingName = pendingName(context, type, item);
        List<Map<String, Object>> pending = findPending(context, type, item);
        if (!pending.isEmpty()) {
            long pendingId = ((Number) pending.get(0).get("id")).longValue();
            requirePromptIfMissing(item, promptIsEmpty(pending.get(0).get("prompt")) || promptPolicy == AssetPromptPolicy.REGENERATE_ALL);
            updateMetadata(context, type, pendingId, item, pendingName, false);
            writeAssetPrompt(context, type, pendingId, item, promptPolicy);
            return new ResolvedAsset(pendingId, item.path("localKey").asText(), type);
        }
        List<Map<String, Object>> matches = findExactMatches(context, type, normalized);
        if (matches.size() > 1 || item.path("deferIdentity").asBoolean()) {
            if (!item.path("deferIdentity").asBoolean())
                throw new AssetIdentityAmbiguityException(json.createArrayNode().add(identityConflict(context, type, item, matches)));
            requirePromptIfMissing(item, true);
            long pendingId = insertIdentity(context, type, item, pendingName);
            updateMetadata(context, type, pendingId, item, pendingName, true);
            ObjectNode metadata = metadata(jdbc.queryForObject("select content_json from " + TABLES.get(type) + " where id=?", String.class, pendingId));
            ObjectNode resolution = metadata.putObject("identityResolution");
            resolution.put("status", "PENDING_NORMALIZATION");
            resolution.put("episodeId", context.episodeId());
            resolution.put("localKey", item.path("localKey").asText());
            resolution.put("contentFingerprint", context.runState().require("currentEpisodeFingerprint", String.class));
            ArrayNode candidates = resolution.putArray("candidateKeys");
            matches.forEach(row -> candidates.add(PREFIXES.get(type) + row.get("id")));
            jdbc.update("update " + TABLES.get(type) + " set content_json=? where id=?", metadata.toString(), pendingId);
            writeAssetPrompt(context, type, pendingId, item, promptPolicy);
            return new ResolvedAsset(pendingId, item.path("localKey").asText(), type);
        }
        long id;
        boolean created;
        if (matches.isEmpty()) {
            requirePromptIfMissing(item, true);
            id = insertIdentity(context, type, item, normalized);
            created = true;
        } else {
            id = ((Number) matches.get(0).get("id")).longValue();
            requirePromptIfMissing(item, promptIsEmpty(matches.get(0).get("prompt")) || promptPolicy == AssetPromptPolicy.REGENERATE_ALL);
            created = false;
        }
        updateMetadata(context, type, id, item, normalized, created);
        writeAssetPrompt(context, type, id, item, promptPolicy);
        return new ResolvedAsset(id, item.path("localKey").asText(), type);
    }

    private String pendingName(ToolExecutionContext c, String type, JsonNode item) {
        return "pending:" + sha256(type + ":" + c.episodeId() + ":"
            + c.runState().require("currentEpisodeFingerprint", String.class) + ":"
            + item.path("localKey").asText() + ":" + AssetIdentityNormalizer.normalize(item.path("name").asText())
            + ":" + item.path("evidence").asText());
    }

    private List<Map<String, Object>> findPending(ToolExecutionContext c, String type, JsonNode item) {
        return jdbc.queryForList("select id,prompt from " + TABLES.get(type)
            + " where tenant_id=? and project_id=? and script_id=? and normalized_name=? and deleted_at is null for update",
            c.tenantId(), c.projectId(), c.scriptId(), pendingName(c, type, item));
    }

    private ObjectNode metadata(Object raw) {
        if (raw == null) return json.createObjectNode();
        try {
            JsonNode value = json.readTree(String.valueOf(raw));
            return value instanceof ObjectNode object ? object : json.createObjectNode();
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("资产元数据损坏。", error);
        }
    }

    /** Check all identities before writing, so one correction can address every conflict. */
    private void inspectIdentityConflicts(ToolExecutionContext c, JsonNode payload) {
        ArrayNode conflicts = json.createArrayNode();
        for (String type : List.of("CHARACTER", "SCENE", "PROP")) {
            String field = switch (type) { case "CHARACTER" -> "characters"; case "SCENE" -> "scenes"; default -> "props"; };
            List<Map<String, Object>> inventory = null;
            for (JsonNode item : payload.path(field)) {
                if (item.path("deferIdentity").asBoolean() || !item.path("assetKey").asText("").isBlank()) continue;
                String normalized = AssetIdentityNormalizer.normalize(item.path("name").asText());
                lockIdentity(c, type, normalized);
                if (inventory == null) inventory = findActiveIdentities(c, type);
                String pendingName = pendingName(c, type, item);
                if (inventory.stream().anyMatch(row -> pendingName.equals(row.get("normalized_name")))) continue;
                List<Map<String, Object>> matches = exactMatches(inventory, normalized);
                if (matches.size() > 1) conflicts.add(identityConflict(c, type, item, matches));
            }
        }
        if (!conflicts.isEmpty()) throw new AssetIdentityAmbiguityException(conflicts);
    }

    private ObjectNode identityConflict(ToolExecutionContext c, String type, JsonNode item, List<Map<String, Object>> matches) {
        ObjectNode conflict = json.createObjectNode().put("assetType", type)
            .put("localKey", item.path("localKey").asText()).put("name", item.path("name").asText())
            .put("evidence", item.path("evidence").asText()).put("candidateCount", matches.size());
        ArrayNode candidates = conflict.putArray("candidates");
        // Details are bounded; omitted candidates must never be guessed from their names.
        conflict.put("truncated", matches.size() > 8);
        for (Map<String, Object> row : matches.stream().limit(8).toList()) {
            ObjectNode candidate = candidates.addObject().put("assetKey", PREFIXES.get(type) + row.get("id"))
                .put("name", String.valueOf(row.get("name"))).put("hasPrompt", !promptIsEmpty(row.get("prompt")));
            ObjectNode content = metadata(row.get("content_json"));
            ArrayNode aliasNames = candidate.putArray("aliases");
            for (JsonNode alias : content.path("aliases")) {
                if (aliasNames.size() == 12) break;
                aliasNames.addObject().put("name", alias.isTextual() ? alias.asText() : alias.path("name").asText());
            }
            for (String field : List.of("identity", "appearance", "description", "plot_function", "related_character")) {
                if (row.get(field) != null) {
                    String value = String.valueOf(row.get(field));
                    candidate.put(field, value.substring(0, Math.min(1000, value.length())));
                    if (value.length() > 1000) candidate.put("metadataTruncated", true);
                }
            }
            if (content.path("aliases").size() > 12) candidate.put("metadataTruncated", true);
            for (String field : List.of("description", "evidence", "lastEvidence")) {
                if (content.hasNonNull(field)) {
                    String value = content.path(field).asText();
                    candidate.put(field, value.substring(0, Math.min(1000, value.length())));
                    if (value.length() > 1000) candidate.put("metadataTruncated", true);
                }
            }
            ArrayNode sources = candidate.putArray("sourceEpisodes");
            var episodes = jdbc.queryForList("""
                select distinct e.id, e.episode_no, e.content from asset_visual_variant_episode b
                join script_episode e on e.id=b.episode_id and e.tenant_id=b.tenant_id and e.project_id=b.project_id and e.script_id=b.script_id
                where b.tenant_id=? and b.project_id=? and b.script_id=? and b.asset_type=? and b.asset_id=?
                  and b.binding_status='ACTIVE' and b.retired_at is null and e.status='ACTIVE' and e.retired_at is null
                order by e.id desc limit 3
                """, c.tenantId(), c.projectId(), c.scriptId(), type, row.get("id"));
            for (var episode : episodes) {
                String text = String.valueOf(episode.get("content"));
                String evidence = content.path("evidence").asText();
                int offset = evidence.isBlank() ? -1 : text.indexOf(evidence);
                if (offset < 0) offset = text.indexOf(String.valueOf(row.get("name")));
                int from = Math.max(0, offset - 200);
                sources.addObject().put("episodeId", ((Number) episode.get("id")).longValue())
                    .put("episodeNo", ((Number) episode.get("episode_no")).intValue())
                    .put("excerpt", text.substring(from, Math.min(text.length(), from + 1200)))
                    .put("contentTruncated", text.length() > 1200);
            }
        }
        return conflict;
    }

    private List<Map<String, Object>> findById(ToolExecutionContext context, String type, long id) {
        return jdbc.queryForList("select * from " + TABLES.get(type)
                + " where id = ? and tenant_id = ? and project_id = ? and script_id = ? and deleted_at is null for update",
            id, context.tenantId(), context.projectId(), context.scriptId());
    }

    private List<Map<String, Object>> findExactMatches(
        ToolExecutionContext context, String type, String normalized
    ) {
        return exactMatches(findActiveIdentities(context, type), normalized);
    }

    private List<Map<String, Object>> findActiveIdentities(ToolExecutionContext context, String type) {
        return jdbc.queryForList(
            "select * from " + TABLES.get(type)
                + " where tenant_id = ? and project_id = ? and script_id = ? and deleted_at is null for update",
            context.tenantId(), context.projectId(), context.scriptId());
    }

    private List<Map<String, Object>> exactMatches(List<Map<String, Object>> rows, String normalized) {
        return rows.stream().filter(row -> !"PENDING_NORMALIZATION".equals(metadata(row.get("content_json"))
                .path("identityResolution").path("status").asText()))
            .filter(row -> normalized.equals(String.valueOf(row.get("normalized_name")))
                || normalized.equals(AssetIdentityNormalizer.normalize(String.valueOf(row.get("name"))))
                || aliases(row.get("content_json")).contains(normalized)).toList();
    }

    private Set<String> aliases(Object raw) {
        Set<String> result = new HashSet<>();
        if (raw == null) return result;
        try {
            JsonNode node = json.readTree(String.valueOf(raw)).path("aliases");
            for (JsonNode alias : node) {
                String value = alias.isTextual() ? alias.asText() : alias.path("name").asText();
                result.add(AssetIdentityNormalizer.normalize(value));
            }
            return result;
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("资产元数据损坏。", exception);
        }
    }

    private void lockIdentity(ToolExecutionContext context, String type, String normalized) {
        jdbc.update("""
            insert into script_asset_identity_lock
              (tenant_id, project_id, script_id, asset_type, normalized_name, created_at)
            values (?, ?, ?, ?, ?, now())
            on duplicate key update id = id
            """, context.tenantId(), context.projectId(), context.scriptId(), type, normalized);
        jdbc.queryForObject("""
            select id from script_asset_identity_lock
             where tenant_id = ? and project_id = ? and script_id = ?
               and asset_type = ? and normalized_name = ? for update
            """, Long.class, context.tenantId(), context.projectId(), context.scriptId(), type, normalized);
    }

    private long insertIdentity(ToolExecutionContext context, String type, JsonNode item, String normalized) {
        String table = TABLES.get(type);
        String columns;
        String values;
        List<Object> args = new ArrayList<>(List.of(
            context.tenantId(), context.projectId(), context.scriptId(), item.path("name").asText().trim(), normalized));
        if ("CHARACTER".equals(type)) {
            columns = "role_type";
            values = "'SUPPORTING'";
        } else if ("SCENE".equals(type)) {
            columns = "scene_type";
            values = "'LOCATION'";
        } else {
            columns = "prop_type";
            values = "'KEY_PROP'";
        }
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("insert into " + table
                + " (tenant_id, project_id, script_id, name, normalized_name, " + columns
                + ", status, source, generated_by_run_id, created_by, created_at, updated_at)"
                + " values (?, ?, ?, ?, ?, " + values + ", 'CONFIRMED', 'AI', ?, ?, now(), now())",
                java.sql.Statement.RETURN_GENERATED_KEYS);
            int i = 1;
            for (Object arg : args) statement.setObject(i++, arg);
            statement.setObject(i++, context.agentRunId());
            statement.setLong(i, context.userId());
            return statement;
        }, key);
        Number id = generatedId(key);
        if (id == null) throw new IllegalStateException("资产 id 未生成。");
        return id.longValue();
    }

    private void updateMetadata(
        ToolExecutionContext context, String type, long id, JsonNode item, String normalized, boolean created
    ) {
        if (!created) {
            mergeExistingMetadata(type, id, item);
            return;
        }
        ObjectNode metadata = json.createObjectNode();
        metadata.set("aliases", item.path("aliases").deepCopy());
        metadata.put("evidence", item.path("evidence").asText());
        if (item.has("description") && !item.path("description").isNull()) {
            metadata.put("description", item.path("description").asText());
        }
        if (item.has("ownerCharacterLocalKey") && !item.path("ownerCharacterLocalKey").isNull()) {
            metadata.put("ownerCharacterLocalKey", item.path("ownerCharacterLocalKey").asText());
        }
        String runSql = ", source = 'AI', generated_by_run_id = ?";
        List<Object> args = new ArrayList<>(List.of(
            item.path("name").asText().trim(), normalized, metadata.toString()));
        args.add(context.agentRunId());
        args.add(id);
        jdbc.update("update " + TABLES.get(type)
            + " set name = ?, normalized_name = ?, content_json = ?" + runSql
            + ", updated_at = now() where id = ?", args.toArray());
    }

    private void mergeExistingMetadata(String type, long id, JsonNode item) {
        Map<String, Object> row = jdbc.queryForMap(
            "select name, normalized_name, content_json from " + TABLES.get(type) + " where id = ? for update", id);
        ObjectNode metadata = json.createObjectNode();
        Object raw = row.get("content_json");
        if (raw != null) {
            try {
                JsonNode existing = json.readTree(String.valueOf(raw));
                if (existing.isObject()) metadata.setAll((ObjectNode) existing);
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("资产元数据损坏。", exception);
            }
        }
        Map<String, JsonNode> aliasesByName = new LinkedHashMap<>();
        for (JsonNode alias : metadata.path("aliases")) {
            String name = alias.isTextual() ? alias.asText() : alias.path("name").asText();
            if (!name.isBlank()) aliasesByName.put(AssetIdentityNormalizer.normalize(name), alias.deepCopy());
        }
        for (JsonNode alias : item.path("aliases")) {
            String name = alias.path("name").asText();
            if (!name.isBlank()) aliasesByName.putIfAbsent(AssetIdentityNormalizer.normalize(name), alias.deepCopy());
        }
        String canonicalNormalized = String.valueOf(row.get("normalized_name"));
        String proposedName = item.path("name").asText().trim();
        if (!proposedName.isBlank() && !canonicalNormalized.equals(AssetIdentityNormalizer.normalize(proposedName))) {
            ObjectNode alias = json.createObjectNode();
            alias.put("name", proposedName);
            alias.put("evidence", item.path("evidence").asText());
            aliasesByName.putIfAbsent(AssetIdentityNormalizer.normalize(proposedName), alias);
        }
        ArrayNode aliases = json.createArrayNode();
        aliasesByName.values().forEach(aliases::add);
        metadata.set("aliases", aliases);
        metadata.put("lastEvidence", item.path("evidence").asText());
        jdbc.update("update " + TABLES.get(type) + " set content_json = ?, updated_at = now() where id = ?",
            metadata.toString(), id);
    }

    private void validatePropOwners(JsonNode props, Map<String, ResolvedAsset> characters) {
        for (JsonNode prop : props) {
            JsonNode owner = prop.path("ownerCharacterLocalKey");
            if (owner.isTextual() && !owner.asText().isBlank() && !characters.containsKey(owner.asText())) {
                invalid("道具持有人必须引用本次 characters 的 localKey。");
            }
        }
    }

    private void bindExplicitVariants(
        ToolExecutionContext context, String content, String type, String ownerField,
        JsonNode variants, Map<String, ResolvedAsset> owners, List<Binding> bindings,
        AssetPromptPolicy promptPolicy
    ) {
        Set<String> localKeys = new HashSet<>();
        for (JsonNode item : variants) {
            if (!localKeys.add(item.path("localKey").asText())) invalid("运行内形态 key 重复。");
            requireEvidence(content, item.path("evidence").asText(), "形态 " + item.path("name").asText());
            ResolvedAsset owner = owners.get(item.path(ownerField).asText());
            if (owner == null) invalid("形态持有人必须引用本次资产 localKey。");
            long variantId = resolveVariant(context, type, owner.id(), item, promptPolicy);
            bindings.add(new Binding(type, owner.id(), variantId, item.path("preferred").asBoolean(), null));
        }
    }

    private long resolveVariant(
        ToolExecutionContext context, String type, long assetId, JsonNode item, AssetPromptPolicy promptPolicy
    ) {
        String trusted = item.path("variantKey").isTextual() ? item.path("variantKey").asText() : null;
        if (trusted != null && !trusted.isBlank()) {
            long id = parseOpaqueKey(trusted, "v_");
            List<Map<String, Object>> rows = jdbc.queryForList("""
                select prompt from asset_visual_variant
                 where id = ? and tenant_id = ? and project_id = ? and asset_type = ?
                  and asset_id = ? and deleted_at is null
                 for update
                """, id, context.tenantId(), context.projectId(), type, assetId);
            if (rows.size() != 1) invalid("形态 key 不属于对应资产。");
            requirePromptIfMissing(item, promptIsEmpty(rows.get(0).get("prompt")) || promptPolicy == AssetPromptPolicy.REGENERATE_ALL);
            writeVariantPrompt(context, id, item, promptPolicy);
            return id;
        }
        String normalized = AssetIdentityNormalizer.normalize(item.path("name").asText());
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select id, name, prompt from asset_visual_variant
             where tenant_id = ? and project_id = ? and asset_type = ? and asset_id = ?
               and deleted_at is null for update
            """, context.tenantId(), context.projectId(), type, assetId);
        List<Map<String, Object>> matches = rows.stream()
            .filter(row -> normalized.equals(AssetIdentityNormalizer.normalize(String.valueOf(row.get("name")))))
            .toList();
        if (matches.size() > 1) {
            throw new BusinessException(ErrorCode.ENTITY_MATCH_AMBIGUOUS,
                "资产形态匹配不唯一，可选安全 key："
                    + matches.stream().map(row -> "v_" + row.get("id")).toList());
        }
        if (!matches.isEmpty()) {
            long id = ((Number) matches.get(0).get("id")).longValue();
            requirePromptIfMissing(item, promptIsEmpty(matches.get(0).get("prompt")) || promptPolicy == AssetPromptPolicy.REGENERATE_ALL);
            writeVariantPrompt(context, id, item, promptPolicy);
            return id;
        }
        requirePromptIfMissing(item, true);
        long id = insertVariant(context, type, assetId, item.path("name").asText(),
            item.path("description").isNull() ? null : item.path("description").asText(), item);
        writeVariantPrompt(context, id, item, promptPolicy);
        return id;
    }

    private void writeAssetPrompt(ToolExecutionContext context, String type, long id, JsonNode item, AssetPromptPolicy policy) {
        writePromptPackage(context, TABLES.get(type), id, item, policy);
    }

    private void writeVariantPrompt(ToolExecutionContext context, long id, JsonNode item, AssetPromptPolicy policy) {
        writePromptPackage(context, "asset_visual_variant", id, item, policy);
    }

    private void writePromptPackage(ToolExecutionContext context, String table, long id, JsonNode item, AssetPromptPolicy policy) {
        String value = prompt(item);
        if (value == null) return;
        var row = jdbc.queryForMap("select prompt,content_json from " + table + " where id=? for update", id);
        if (policy == AssetPromptPolicy.FILL_EMPTY && !promptIsEmpty(row.get("prompt"))) return;
        boolean complete = "complete".equals(context.runState().get("assetPromptContract", String.class));
        if (complete) {
            for (String field : List.of("prompt", "negativePrompt", "aspectRatio")) {
                String text = item.path(field).asText("");
                if (text.isBlank() || Set.of("同上", "无", "待补充", "参照基础版").contains(text)
                    || text.contains("{值}") || text.contains("待开发"))
                    invalid("完整提示词方案必须提供独立非空的 " + field + "，不能使用占位内容。");
            }
            if (!"FULL".equals(item.path("promptMode").asText())) invalid("完整提示词方案的promptMode必须为FULL。");
            if (table.equals("character_asset")) {
                for (String field : List.of("face", "hair", "body", "gender", "age", "clothing", "fixedSides"))
                    if (item.path("visualIdentity").path(field).asText("").isBlank())
                        invalid("完整方案角色必须提供visualIdentity." + field + "。");
            }
        }
        ObjectNode metadata = metadata(row.get("content_json"));
        ObjectNode spec = metadata.putObject("generationSpec");
        for (String field : List.of("negativePrompt", "aspectRatio", "promptMode"))
            if (item.hasNonNull(field)) spec.set(field, item.get(field));
        spec.put("promptMode", complete ? "FULL" : item.path("promptMode").asText("DELTA"));
        String code = context.runState().get("assetSkillCode", String.class);
        String revision = context.runState().get("assetSkillRevision", String.class);
        if (code != null) spec.put("skillCode", code);
        if (revision != null) spec.put("skillRevision", revision);
        for (String field : List.of("visualIdentity", "artSupplement"))
            if (item.hasNonNull(field)) metadata.set(field, item.get(field));
        jdbc.update("update " + table + " set prompt=?,content_json=?,updated_at=now() where id=?", value, metadata.toString(), id);
    }

    private String prompt(JsonNode item) {
        if (!item.path("prompt").isTextual()) return null;
        String value = item.path("prompt").asText();
        return value.isBlank() ? null : value;
    }

    private void requirePromptIfMissing(JsonNode item, boolean required) {
        if (required && prompt(item) == null) {
            invalid("新建或缺少提示词的资产必须提供非空提示词。");
        }
    }

    private boolean promptIsEmpty(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }

    private long insertVariant(
        ToolExecutionContext context, String type, long assetId, String name,
        String appearance, JsonNode metadata
    ) {
        Integer existing = jdbc.queryForObject("""
            select count(*) from asset_visual_variant
             where tenant_id = ? and project_id = ? and asset_type = ? and asset_id = ?
               and deleted_at is null
            """, Integer.class, context.tenantId(), context.projectId(), type, assetId);
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                insert into asset_visual_variant
                  (tenant_id, project_id, asset_type, asset_id, name, appearance, source_type,
                   generation_status, is_primary, created_by, content_json, generated_by_run_id,
                   created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'AI', 'NOT_STARTED', ?, ?, ?, ?, now(), now())
                """, java.sql.Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, context.tenantId());
            statement.setLong(2, context.projectId());
            statement.setString(3, type);
            statement.setLong(4, assetId);
            statement.setString(5, name);
            statement.setString(6, appearance);
            statement.setBoolean(7, existing != null && existing == 0);
            statement.setLong(8, context.userId());
            statement.setString(9, metadata == null ? null : metadata.toString());
            statement.setObject(10, context.agentRunId());
            return statement;
        }, key);
        Number id = generatedId(key);
        if (id == null) throw new IllegalStateException("形态 id 未生成。");
        return id.longValue();
    }

    private void addDefaultBindings(
        ToolExecutionContext context, String type, Map<String, ResolvedAsset> assets, List<Binding> bindings
    ) {
        Set<Long> bound = new HashSet<>();
        bindings.stream().filter(binding -> type.equals(binding.type())).forEach(binding -> bound.add(binding.assetId()));
        for (ResolvedAsset asset : assets.values()) {
            if (bound.contains(asset.id())) continue;
            List<Long> primary = jdbc.queryForList("""
                select id from asset_visual_variant
                 where tenant_id = ? and project_id = ? and asset_type = ? and asset_id = ?
                   and deleted_at is null order by is_primary desc, id limit 1
                """, Long.class, context.tenantId(), context.projectId(), type, asset.id());
            long variantId = primary.isEmpty()
                ? insertVariant(context, type, asset.id(), defaultVariantName(type), null, null)
                : primary.get(0);
            bindings.add(new Binding(type, asset.id(), variantId, true, null));
        }
    }

    private void applySceneUsage(
        JsonNode scenes, Map<String, ResolvedAsset> resolved, List<Binding> bindings, String content
    ) {
        Map<Long, ObjectNode> usage = new HashMap<>();
        for (JsonNode scene : scenes) {
            ResolvedAsset asset = resolved.get(scene.path("localKey").asText());
            ObjectNode value = json.createObjectNode();
            if (scene.path("timeAtmosphere").isTextual()) {
                value.put("timeAtmosphere", scene.path("timeAtmosphere").asText());
            }
            if (scene.path("usageEvidence").isTextual()) {
                requireEvidence(content, scene.path("usageEvidence").asText(), "场景使用信息");
                value.put("evidence", scene.path("usageEvidence").asText());
            }
            if (!value.isEmpty()) usage.put(asset.id(), value);
        }
        for (int i = 0; i < bindings.size(); i++) {
            Binding binding = bindings.get(i);
            if ("SCENE".equals(binding.type()) && usage.containsKey(binding.assetId())) {
                bindings.set(i, new Binding(binding.type(), binding.assetId(), binding.variantId(),
                    binding.preferred(), usage.get(binding.assetId()).toString()));
            }
        }
    }

    private void enforcePreferred(List<Binding> bindings) {
        Map<String, Integer> preferred = new HashMap<>();
        for (Binding binding : bindings) {
            if (!binding.preferred()) continue;
            String owner = binding.type() + ":" + binding.assetId();
            if (preferred.merge(owner, 1, Integer::sum) > 1) {
                invalid("同一资产在一集内只能有一个首选形态。");
            }
        }
    }

    private void collectResolvedPreferredErrors(JsonNode items, String field, String ownerField,
                                               Map<String, ResolvedAsset> owners, List<String> errors) {
        Map<Long, Integer> firstPreferred = new HashMap<>();
        for (int i = 0; i < items.size(); i++) {
            JsonNode item = items.get(i);
            if (!item.path("preferred").asBoolean()) continue;
            ResolvedAsset owner = owners.get(item.path(ownerField).asText());
            Integer first = firstPreferred.putIfAbsent(owner.id(), i);
            if (first != null) {
                errors.add("$." + field + "[" + i + "].preferred 与 $." + field + "[" + first
                    + "].preferred 引用了同一正式资产，只能保留一个首选形态；保留形态记录并修正 preferred。");
            }
        }
    }

    private void replaceBindings(ToolExecutionContext context, List<Binding> bindings, AssetRecognitionScope scope) {
        String typeFilter = scope == AssetRecognitionScope.ALL ? "" : " and asset_type = ?";
        List<Object> retireArgs = new ArrayList<>(List.of(
            context.tenantId(), context.projectId(), context.scriptId(), context.episodeId()));
        if (scope != AssetRecognitionScope.ALL) retireArgs.add(scope.name());
        jdbc.update("""
            update asset_visual_variant_episode
               set binding_status = 'RETIRED', retired_at = now(), updated_at = now()
             where tenant_id = ? and project_id = ? and script_id = ? and episode_id = ?
               and generated_by_run_id is not null and retired_at is null
            """.replace("retired_at is null", "retired_at is null" + typeFilter), retireArgs.toArray());
        for (Binding binding : bindings) {
            Integer active = jdbc.queryForObject("""
                select count(*) from asset_visual_variant_episode
                 where variant_id = ? and episode_id = ? and retired_at is null
                """, Integer.class, binding.variantId(), context.episodeId());
            if (active != null && active > 0) continue;
            jdbc.update("""
                insert into asset_visual_variant_episode
                  (tenant_id, project_id, script_id, episode_id, asset_type, asset_id, variant_id,
                   is_preferred, binding_status, created_by, content_json, generated_by_run_id,
                   created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, now(), now())
                """, context.tenantId(), context.projectId(), context.scriptId(), context.episodeId(),
                binding.type(), binding.assetId(), binding.variantId(), binding.preferred(),
                context.userId(), binding.contentJson(), context.agentRunId());
        }
    }

    private AssetRecognitionScope scope(ToolExecutionContext context) {
        String value = context.runState().get("assetScope", String.class);
        try {
            return value == null ? AssetRecognitionScope.ALL : AssetRecognitionScope.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "资产识别范围无效。");
        }
    }

    private AssetPromptPolicy promptPolicy(ToolExecutionContext context) {
        String value = context.runState().get("assetPromptPolicy", String.class);
        try {
            return value == null ? AssetPromptPolicy.FILL_EMPTY : AssetPromptPolicy.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "资产提示词策略无效。");
        }
    }

    private void validateScopePayload(JsonNode payload, AssetRecognitionScope scope) {
        if (scope == AssetRecognitionScope.ALL) return;
        Map<String, String> collections = Map.of(
            "characters", "CHARACTER", "characterLooks", "CHARACTER",
            "scenes", "SCENE", "sceneVariants", "SCENE", "props", "PROP", "propVariants", "PROP");
        collections.forEach((field, type) -> {
            if (!scope.name().equals(type) && !payload.path(field).isEmpty()) {
                invalid("当前资产识别范围不允许提交 " + field + "。" );
            }
        });
    }

    private void validateAiCharacterPrompts(ToolExecutionContext context, JsonNode characters) {
        if (context.agentRunId() == null || "complete".equals(context.runState().get("assetPromptContract", String.class))) return;
        for (JsonNode character : characters) {
            String value = prompt(character);
            if (value == null) continue;
            if (character.path("groupPortrait").asBoolean(false)) {
                if (!value.startsWith("## 任务：生成多人参考图") || value.contains("{值}")
                    || value.lines().noneMatch(line -> line.strip().matches("群体外观[:：]\\s*\\S.*"))) {
                    invalid("群像角色主体提示词须以「## 任务：生成多人参考图」开头，并另起一行用「群体外观:」填写实际外观描述。");
                }
                continue;
            }
            boolean valid = value.startsWith("## 任务：完成角色的上半身正面平视特写")
                && value.contains("角色描述:")
                && !value.contains("{值}");
            for (String field : CHARACTER_PROMPT_FIELDS) {
                valid = valid && value.contains("- **" + field + "**:");
            }
            if (!valid) {
                invalid("角色主体提示词必须使用规定的 Markdown 角色设定图模板，并包含完整任务段、角色描述及全部字段；请移除单场地点、动作、临时表情情绪、手持剧情道具和镜头语言后重试。");
            }
        }
    }

    private long upsertCoverage(
        ToolExecutionContext context, int schemaVersion, String fingerprint, JsonNode diagnostic
    ) {
        jdbc.update("""
            insert into script_episode_asset_analysis
              (tenant_id, project_id, script_id, episode_id, schema_version, content_fingerprint,
               content_json, generated_by_run_id, created_by, updated_by, created_at, updated_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
            on duplicate key update schema_version = values(schema_version),
              content_fingerprint = values(content_fingerprint), content_json = values(content_json),
              generated_by_run_id = values(generated_by_run_id), updated_by = values(updated_by),
              updated_at = now()
            """, context.tenantId(), context.projectId(), context.scriptId(), context.episodeId(),
            schemaVersion, fingerprint, diagnostic.toString(), context.agentRunId(),
            context.userId(), context.userId());
        return jdbc.queryForObject("""
            select id from script_episode_asset_analysis where tenant_id = ? and episode_id = ?
            """, Long.class, context.tenantId(), context.episodeId());
    }

    private long parseOpaqueKey(String key, String prefix) {
        if (!key.startsWith(prefix)) invalid("资产 key 类型不匹配。");
        try {
            return Long.parseLong(key.substring(prefix.length()));
        } catch (NumberFormatException exception) {
            invalid("资产 key 格式不正确。");
            return -1;
        }
    }

    private void requireEvidence(String content, String evidence, String label) {
        if (evidence == null || evidence.isBlank() || !content.contains(evidence)) {
            invalid(label + " 的证据必须逐字存在于当前剧集。");
        }
    }

    private void invalid(String message) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }

    private String defaultVariantName(String type) {
        return "SCENE".equals(type) ? "默认场景" : "默认形态";
    }

    private String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Number generatedId(KeyHolder key) {
        if (key.getKeys() != null && key.getKeys().get("id") instanceof Number id) return id;
        return key.getKey();
    }

    private record ReadEpisode(String episodeKey, String content, String fingerprint) {}
    private record ResolvedAsset(long id, String localKey, String type) {}
    private record Binding(String type, long assetId, long variantId, boolean preferred, String contentJson) {}
}

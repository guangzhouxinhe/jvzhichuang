package com.antshorttv.workflowagent.tool;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.project.StoryboardSkillVersion;
import com.antshorttv.script.StoryboardAssetReferenceEntity;
import com.antshorttv.script.StoryboardAssetReferenceRepository;
import com.antshorttv.script.StoryboardSpeakerPrefix;
import com.antshorttv.workflowagent.skill.StoryboardPromptLayout;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.EpisodeSourceSegment;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.SourceSegmentType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoryboardToolDataService {
    public static final String FIXED_MEDIA_CONSTRAINT =
        "视频中不得出现任何字幕、文字叠加、纯画面，不要bgm，不要配乐。";
    public static final String FIXED_CONSISTENCY_CONSTRAINT =
        "保持<人物身份、数量、服装、道具归属、空间方向和声音关系>稳定。";
    private static final Pattern ACTION_DENSITY_PATTERN = Pattern.compile(
        ".*(随后|然后|接着|继而|并且|同时又|after that|then).*", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED_TEXT = Pattern.compile(
        "\\\"[^\\\"]*\\\"|'[^']*'|“[^”]*”|‘[^’]*’");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final StoryboardAssetReferenceRepository referenceRepository;
    private final VoiceReferenceCatalogService voiceCatalog;

    public StoryboardToolDataService(
        JdbcTemplate jdbc,
        ObjectMapper json,
        StoryboardAssetReferenceRepository referenceRepository,
        VoiceReferenceCatalogService voiceCatalog
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.referenceRepository = referenceRepository;
        this.voiceCatalog = voiceCatalog;
    }

    @Transactional
    public JsonNode saveEpisodeStoryboards(ToolExecutionContext context, JsonNode payload) {
        requireTrustedScope(context);
        String source = context.runState().require("currentEpisodeContent", String.class);
        String trustedFingerprint = context.runState().require("currentEpisodeFingerprint", String.class);
        String suppliedFingerprint = requiredText(payload, "episodeFingerprint");
        if (!trustedFingerprint.equals(suppliedFingerprint)) {
            throw validation("STALE_FINGERPRINT", "$.episodeFingerprint", null,
                "分镜来源指纹与本次读取的当前剧集不一致。");
        }
        int schemaVersion = payload.path("schemaVersion").asInt();
        if (schemaVersion != (freeform(context) ? 4 : 3)) {
            throw invalid("不支持的分镜 Schema 版本。");
        }
        JsonNode submitted = payload.path("storyboards");
        if (!submitted.isArray() || submitted.isEmpty()) {
            throw invalid("必须提交当前集完整且非空的分镜集合。");
        }

        Episode episode = lockEpisode(context);
        if (!trustedFingerprint.equals(episode.fingerprint())) {
            throw validation("STALE_FINGERPRINT", "$.episodeFingerprint", null,
                "当前剧集内容已变化，请重新生成分镜。");
        }
        if (context.executionId() != null) {
            Integer automatic = jdbc.queryForObject("""
                select count(*) from storyboard_generation_admission
                 where tenant_id=? and project_id=? and episode_id=?
                   and source_fingerprint=? and execution_id=? and origin='AUTO'
                """, Integer.class, context.tenantId(), context.projectId(), context.episodeId(),
                trustedFingerprint, context.executionId());
            if ((automatic != null && automatic > 0) || (context.runState().get("boardMaxSeconds",Integer.class)!=null
                && !Boolean.TRUE.equals(context.runState().get("overwritePrompts",Boolean.class)))) {
                Integer existing = jdbc.queryForObject("""
                    select count(*) from storyboard
                     where tenant_id=? and project_id=? and deleted_at is null
                       and (episode_id=? or (episode_id is null and script_id=? and episode_no=?))
                    """, Integer.class, context.tenantId(), context.projectId(), context.episodeId(),
                    context.scriptId(), episode.episodeNo());
                if (existing != null && existing > 0) {
                    throw invalid("当前剧集已有分镜，未确认覆盖，已停止保存。");
                }
            }
        }
        boolean overwritePrompts = Boolean.TRUE.equals(context.runState().get("overwritePrompts", Boolean.class));
        Map<String, ProtectedBoard> preserved = preservedBoards(
            context.tenantId(), context.projectId(), context.episodeId(), overwritePrompts, true);
        String visualStyle = projectVisualStyle(context);
        List<EpisodeSourceSegment> segments = trustedSegments(context);
        LockedMaterialSnapshot lockedMaterials = loadLockedMaterials(context);
        boolean materialOverwrite = Boolean.TRUE.equals(
            context.runState().get("materialOverwrite", Boolean.class));
        // A project can switch schemes while this queued run is executing.
        Boolean frozenV2 = context.runState().get("storyboardSkillV2", Boolean.class);
        StoryboardSkillVersion skillVersion = frozenV2 != null ? (frozenV2 ? StoryboardSkillVersion.V2 : StoryboardSkillVersion.V1) : StoryboardSkillVersion.resolve(jdbc.queryForObject(
            "select storyboard_skill_version from project where id=? and tenant_id=? and deleted_at is null",
            String.class, context.projectId(), context.tenantId()));
        StoryboardNormalizer.Result normalization = new StoryboardNormalizer(json).normalize(submitted, segments, skillVersion);
        if (freeform(context)) {
            for (int i = 0; i < submitted.size(); i++) {
                var before = submitted.get(i);
                var after = normalization.storyboards().get(i);
                if (!before.path("storyboardNo").equals(after.path("storyboardNo"))
                    || !before.path("sourceTo").equals(after.path("sourceTo")))
                    throw validation("BOARD_RANGE_INVALID", "$.storyboards[" + i + "]", i + 1, "请核对分镜编号和截止段。");
                for (int j = 0; j < before.path("shots").size(); j++) {
                    var shot = before.path("shots").get(j);
                    var normalized = after.path("shots").get(j);
                    if (!shot.path("shotNo").equals(normalized.path("shotNo"))
                        || !shot.path("sourceAnchor").equals(normalized.path("sourceAnchor"))
                        || !shot.path("durationSeconds").equals(normalized.path("durationSeconds")))
                        throw validation("SHOT_RANGE_INVALID", "$.storyboards[" + i + "].shots[" + j + "]", i + 1,
                            "请核对镜号、时长和累计截止段。");
                }
            }
        }
        submitted = normalization.storyboards();
        List<ValidatedStoryboard> validated;
        try {
            validated = validateAll(context, source, segments, submitted, visualStyle,
                lockedMaterials, materialOverwrite, skillVersion);
        } catch (BusinessException error) {
            if (error instanceof WorkflowToolValidationException
                || error.getErrorCode() != ErrorCode.WORKFLOW_AGENT_TOOL_INVALID) throw error;
            throw new WorkflowToolValidationException(error.getMessage(),
                Map.of("validationCode", "STORYBOARD_CONTENT_INVALID"));
        }
        ArrayNode classificationWarnings = classificationWarnings(segments);
        ArrayNode lockCarryWarnings = lockCarryWarnings(lockedMaterials, materialOverwrite);
        int fallbackItemCount = payload.path("_fallbackItemCount").asInt(0);
        int correctedItemCount = payload.path("_correctedItemCount").asInt(0);
        int unresolvedAssetCount = validated.stream()
            .mapToInt(board -> board.materials.unresolvedCount()).sum();
        int assetPendingCount = validated.stream()
            .mapToInt(board -> board.materials.assetPendingCount()).sum();
        for (ValidatedStoryboard board : validated) {
            ObjectNode diagnostics = ((ObjectNode) board.plan).putObject("diagnostics");
            diagnostics.put("normalizationCount", normalization.normalizedFieldCount());
            diagnostics.put("derivedSoundCount", normalization.derivedSoundCount());
            diagnostics.set("normalizationFindings", findings(normalization.findings()));
            diagnostics.set("actionWarnings", board.plan.path("warnings").deepCopy());
            diagnostics.set("classificationWarnings", classificationWarnings.deepCopy());
            diagnostics.set("lockCarryWarnings", lockCarryWarnings.deepCopy());
            diagnostics.put("correctedItemCount", correctedItemCount);
            diagnostics.put("fallbackItemCount", fallbackItemCount);
            diagnostics.put("unresolvedAssetCount", board.materials.unresolvedCount());
            diagnostics.put("assetPendingCount", board.materials.assetPendingCount());
            diagnostics.put("businessCallCount", 0);
            diagnostics.put("technicalRetryCount", 0);
        }

        LocalDateTime publishedAt = LocalDateTime.now();
        Set<String> newRanges = validated.stream().map(board -> board.plan.path("sourceFrom").asText()
            + "|" + board.plan.path("sourceTo").asText()).collect(java.util.stream.Collectors.toSet());
        if (!newRanges.containsAll(preserved.keySet()))
            throw invalid("重新解析改变了受保护分镜的来源范围，已保留原分镜和视频。请保持这些分镜的来源边界。");
        Set<Long> keptIds = preserved.values().stream().map(ProtectedBoard::id).collect(java.util.stream.Collectors.toSet());
        Set<Long> untouchedIds = preserved.values().stream().filter(ProtectedBoard::keepPrompt)
            .map(ProtectedBoard::id).collect(java.util.stream.Collectors.toSet());
        referenceRepository.retireForStoryboards(context.tenantId(), context.projectId(),
            lockedMaterials.storyboardIds().stream().filter(id -> !untouchedIds.contains(id)).toList(), publishedAt);
        for (Long id : lockedMaterials.storyboardIds()) {
            if (!keptIds.contains(id)) jdbc.update("update storyboard set deleted_at=now(),updated_at=now() where id=?", id);
        }
        ArrayNode ids = json.createArrayNode();
        jdbc.update("delete from storyboard_run_member where tenant_id=? and project_id=? and episode_id=? and run_id=?",
            context.tenantId(), context.projectId(), context.episodeId(), context.agentRunId());
        for (ValidatedStoryboard board : validated) {
            ProtectedBoard kept = preserved.get(board.plan.path("sourceFrom").asText() + "|" + board.plan.path("sourceTo").asText());
            if (kept != null && kept.keepPrompt()) {
                jdbc.update("update storyboard set shot_no=?,storyboard_no=? where id=?", board.storyboardNo, board.storyboardNo, kept.id());
                ids.add(kept.id());
            } else {
                long storyboardId = kept == null ? insert(context, episode, board) : kept.id();
                if (kept != null) refreshVideoBackedBoard(storyboardId, board);
                insertReferences(context, storyboardId, board.materials, publishedAt);
                ids.add(storyboardId);
            }
        }
        for (JsonNode id : ids) {
            jdbc.update("insert into storyboard_run_member values(?,?,?,?,?,now())",
                context.tenantId(), context.projectId(), context.episodeId(), context.agentRunId(), id.asLong());
        }
        ObjectNode result = json.createObjectNode();
        result.put("saved", true);
        result.put("episodeId", context.episodeId());
        result.put("storyboardCount", validated.size());
        result.put("preservedStoryboardCount", preserved.size());
        result.set("storyboardIds", ids);
        result.put("normalizationCount", normalization.normalizedFieldCount());
        result.put("derivedSoundCount", normalization.derivedSoundCount());
        result.set("normalizationFindings", findings(normalization.findings()));
        result.put("correctedItemCount", correctedItemCount);
        result.put("fallbackItemCount", fallbackItemCount);
        result.put("unresolvedAssetCount", unresolvedAssetCount);
        result.put("assetPendingCount", assetPendingCount);
        result.put("businessCallCount", 0);
        result.put("technicalRetryCount", 0);
        ArrayNode actionWarnings = result.putArray("actionWarnings");
        validated.forEach(board -> board.plan.path("warnings").forEach(actionWarnings::add));
        result.set("classificationWarnings", classificationWarnings);
        result.set("lockCarryWarnings", lockCarryWarnings);
        return result;
    }

    public void requireReparseAllowed(Long tenantId, Long projectId, Long episodeId) {
        preservedBoards(tenantId, projectId, episodeId, false, false);
    }

    public List<Map<String, String>> protectedSourceRanges(Long tenantId, Long projectId, Long episodeId) {
        return protectedSourceRanges(tenantId, projectId, episodeId, false);
    }

    public List<Map<String, String>> protectedSourceRanges(Long tenantId, Long projectId, Long episodeId, boolean overwritePrompts) {
        return preservedBoards(tenantId, projectId, episodeId, overwritePrompts, false).keySet().stream().map(range -> {
            String[] bounds = range.split("\\|", 2);
            return Map.of("sourceFrom", bounds[0], "sourceTo", bounds[1]);
        }).toList();
    }

    private record ProtectedBoard(long id, boolean keepPrompt) {}

    private Map<String, ProtectedBoard> preservedBoards(Long tenantId, Long projectId, Long episodeId,
        boolean overwritePrompts, boolean lock) {
        var rows = jdbc.queryForList("""
            select s.id,s.prompt_document_json,s.shot_plan_json,s.source_fingerprint,e.content_fingerprint,
                   case when s.current_video_result_id is not null or s.current_video_material_id is not null
                        or trim(coalesce(s.current_video_url,'')) <> '' or s.current_shot_result_id is not null
                        or trim(coalesce(s.current_shot_video_url,'')) <> ''
                        or exists (select 1 from ai_video_result r where r.tenant_id=s.tenant_id
                                   and r.project_id=s.project_id and r.storyboard_id=s.id and r.status='ACTIVE')
                        or exists (select 1 from shot_compose_result r where r.tenant_id=s.tenant_id
                                   and r.project_id=s.project_id and r.storyboard_id=s.id and r.status='ACTIVE')
                        or exists (select 1 from ai_video_task t where t.tenant_id=s.tenant_id
                                   and t.project_id=s.project_id and t.storyboard_id=s.id and t.deleted_at is null
                                   and t.status in ('PENDING','SUBMITTING','GENERATING'))
                        then 1 else 0 end as has_video
              from storyboard s join script_episode e on e.id=s.episode_id and e.tenant_id=s.tenant_id and e.project_id=s.project_id
             where s.tenant_id=? and s.project_id=? and s.episode_id=? and s.deleted_at is null
            """ + (lock ? " for update" : ""), tenantId, projectId, episodeId);
        Map<String, ProtectedBoard> preserved = new LinkedHashMap<>();
        for (var row : rows) {
            boolean hasVideo = ((Number) row.get("has_video")).intValue() == 1;
            boolean keepPrompt = false;
            try {
                if (!overwritePrompts && row.get("prompt_document_json") != null) {
                    JsonNode saved = json.readTree(String.valueOf(row.get("prompt_document_json")));
                    if (saved == null || !saved.isObject() || !saved.path("nodes").isArray()
                        || (saved.path("version").asInt() != 2 && saved.path("version").asInt() != 3)) {
                        throw invalid("当前剧集的提示词文档无法读取，请先检查已有分镜，避免重新解析覆盖内容。");
                    }
                    keepPrompt = saved.path("manuallyEdited").asBoolean(false);
                }
            } catch (JsonProcessingException malformed) {
                throw invalid("当前剧集的提示词文档无法读取，请先检查已有分镜，避免重新解析覆盖内容。");
            }
            if (!keepPrompt && !hasVideo) continue;
            String label = hasVideo ? "有视频或视频任务的分镜" : "人工编辑分镜";
            JsonNode plan;
            try {
                plan = json.readTree(String.valueOf(row.get("shot_plan_json")));
            } catch (JsonProcessingException malformed) {
                throw invalid(label + "缺少可信来源范围，不能自动覆盖。");
            }
            if (plan == null || !plan.path("sourceFrom").asText().matches("S\\d{4,}")
                || !plan.path("sourceTo").asText().matches("S\\d{4,}")
                || row.get("source_fingerprint") == null
                || !row.get("source_fingerprint").equals(row.get("content_fingerprint")))
                throw invalid(label + "缺少可信来源或原文已变化，不能自动覆盖。");
            String range = plan.path("sourceFrom").asText() + "|" + plan.path("sourceTo").asText();
            if (preserved.putIfAbsent(range, new ProtectedBoard(((Number) row.get("id")).longValue(), keepPrompt)) != null)
                throw invalid(label + "的来源范围重复，不能自动覆盖。");
        }
        return preserved;
    }

    private ArrayNode findings(List<StoryboardValidationResult.Finding> findings) {
        ArrayNode values = json.createArrayNode();
        for (StoryboardValidationResult.Finding finding : findings) {
            ObjectNode value = values.addObject();
            value.put("code", finding.code());
            value.put("severity", finding.severity().name());
            if (finding.jsonPath() != null) value.put("jsonPath", finding.jsonPath());
            value.put("message", finding.message());
            if (finding.normalizedValue() != null) {
                value.set("normalizedValue", json.valueToTree(finding.normalizedValue()));
            }
        }
        return values;
    }

    @Transactional
    public void annotateRunDiagnostics(
        Long tenantId,
        Long projectId,
        Long episodeId,
        Long runId,
        int businessCallCount,
        int technicalRetryCount
    ) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select id, shot_plan_json from storyboard
             where tenant_id = ? and project_id = ? and episode_id = ? and generated_by_run_id = ?
               and deleted_at is null
             order by storyboard_no
            """, tenantId, projectId, episodeId, runId);
        if (rows.isEmpty()) {
            if (hasCompleteRunSet(tenantId, projectId, episodeId, runId)) return;
            throw new IllegalStateException("本次运行没有可写入诊断信息的正式分镜。");
        }
        for (Map<String, Object> row : rows) {
            try {
                ObjectNode plan = (ObjectNode) json.readTree(String.valueOf(row.get("shot_plan_json")));
                ObjectNode diagnostics = plan.withObject("diagnostics");
                diagnostics.put("businessCallCount", Math.max(0, businessCallCount));
                diagnostics.put("technicalRetryCount", Math.max(0, technicalRetryCount));
                jdbc.update("update storyboard set shot_plan_json = ?, updated_at = now() where id = ?",
                    write(plan), row.get("id"));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("无法更新分镜诊断信息。", exception);
            }
        }
    }

    private ArrayNode classificationWarnings(List<EpisodeSourceSegment> segments) {
        ArrayNode warnings = json.createArrayNode();
        segments.stream().filter(segment -> segment.classificationWarning() != null).forEach(segment -> {
            ObjectNode warning = warnings.addObject();
            warning.put("code", segment.classificationWarning());
            warning.put("segmentId", segment.id());
        });
        return warnings;
    }

    public boolean hasCompleteRunSet(Long tenantId, Long projectId, Long episodeId, Long runId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select count(*) > 0
               and count(*) = count(s.id)
               and count(*) = (select count(*) from storyboard
                 where tenant_id=? and project_id=? and episode_id=? and deleted_at is null)
              from storyboard_run_member m
              left join storyboard s on s.id=m.storyboard_id and s.tenant_id=m.tenant_id
               and s.project_id=m.project_id and s.episode_id=m.episode_id and s.deleted_at is null
               and s.shot_plan_json is not null and s.prompt_document_json is not null
             where m.tenant_id=? and m.project_id=? and m.episode_id=? and m.run_id=?
            """, Boolean.class, tenantId, projectId, episodeId, tenantId, projectId, episodeId, runId));
    }

    private List<ValidatedStoryboard> validateAll(
        ToolExecutionContext context,
        String source,
        List<EpisodeSourceSegment> segments,
        JsonNode submitted,
        String visualStyle,
        LockedMaterialSnapshot lockedMaterials,
        boolean materialOverwrite,
        StoryboardSkillVersion skillVersion
    ) {
        List<ValidatedStoryboard> values = new ArrayList<>();
        var layout = context.runState().get(StoryboardPromptLayout.RUN_STATE_KEY, StoryboardPromptLayout.class);
        Map<String, IndexedSegment> byId = new LinkedHashMap<>();
        List<IndexedSegment> required = new ArrayList<>();
        List<IndexedSegment> sounds = new ArrayList<>();
        for (int ordinal = 0; ordinal < segments.size(); ordinal++) {
            IndexedSegment indexed = new IndexedSegment(ordinal, segments.get(ordinal));
            byId.put(indexed.segment.id(), indexed);
            if (indexed.segment.requiredCoverage()) required.add(indexed);
            if (isSound(indexed.segment.type())) sounds.add(indexed);
        }
        int expectedRequired = 0;
        Set<String> submittedSounds = new HashSet<>();
        for (int index = 0; index < submitted.size(); index++) {
            JsonNode board = submitted.get(index);
            int storyboardNo = board.path("storyboardNo").asInt();
            if (storyboardNo != index + 1) throw invalid("分镜编号必须从 1 连续递增。");
            String fromId = requiredText(board, "sourceFrom");
            String toId = requiredText(board, "sourceTo");
            IndexedSegment from = requireSegment(byId, fromId, storyboardNo);
            IndexedSegment to = requireSegment(byId, toId, storyboardNo);
            if (from.ordinal > to.ordinal) {
                throw validation("SOURCE_SEGMENT_REVERSED", storyboardNo,
                    expectedRequired < required.size() ? required.get(expectedRequired).segment.id() : null,
                    fromId, "分镜来源片段范围顺序颠倒。");
            }
            List<IndexedSegment> covered = required.stream()
                .filter(value -> value.ordinal >= from.ordinal && value.ordinal <= to.ordinal).toList();
            if (covered.isEmpty()) {
                throw validation("SOURCE_SEGMENT_GAP", storyboardNo,
                    expectedRequired < required.size() ? required.get(expectedRequired).segment.id() : null,
                    fromId, "分镜来源范围没有覆盖正文片段。");
            }
            IndexedSegment first = covered.get(0);
            if (expectedRequired >= required.size() || first.ordinal < required.get(expectedRequired).ordinal) {
                throw validation("SOURCE_SEGMENT_OVERLAP", storyboardNo,
                    expectedRequired < required.size() ? required.get(expectedRequired).segment.id() : null,
                    first.segment.id(), "分镜来源片段发生重叠。");
            }
            if (first.ordinal > required.get(expectedRequired).ordinal) {
                throw validation("SOURCE_SEGMENT_GAP", storyboardNo,
                    required.get(expectedRequired).segment.id(), first.segment.id(), "分镜来源片段存在遗漏。");
            }
            expectedRequired += covered.size();

            JsonNode shots = board.path("shots");
            if (!shots.isArray() || shots.size() < skillVersion.minimumShots()) {
                throw invalid("每个正式分镜必须包含至少 " + skillVersion.minimumShots() + " 个内部镜头。");
            }
            BigDecimal total = BigDecimal.ZERO;
            ObjectNode validatedBoard = board.deepCopy();
            validatedBoard.put("sourceText", source.substring(from.segment.startOffset(), to.segment.endOffset()));
            ArrayNode warnings = validatedBoard.putArray("warnings");
            ArrayNode validatedShots = (ArrayNode) validatedBoard.path("shots");
            for (int shotIndex = 0; shotIndex < shots.size(); shotIndex++) {
                JsonNode shot = shots.get(shotIndex);
                ObjectNode validatedShot = (ObjectNode) validatedShots.get(shotIndex);
                validatedShot.put("shotId", java.util.UUID.randomUUID().toString());
                if (shot.path("shotNo").asInt() != shotIndex + 1) {
                    throw invalid("每个分镜内的镜头编号必须从 1 连续递增。");
                }
                BigDecimal duration = shot.path("durationSeconds").decimalValue();
                if (duration.compareTo(new BigDecimal("1.5")) < 0
                    || duration.compareTo(skillVersion.maximumShotDuration()) > 0) {
                    throw invalid("内部镜头时长必须为 1.5 至 " + skillVersion.maximumShotDuration() + " 秒。");
                }
                total = total.add(duration);
                boolean free = layout != null && layout.freeform();
                String action = free ? "" : requiredText(shot, "action");
                if (!free) requiredText(shot, "positioning");
                if (action.length() > 1000) {
                    throw invalid("单个镜头只能承载一个主要动作或一个明确情绪变化。");
                }
                String unquotedAction = QUOTED_TEXT.matcher(action).replaceAll("");
                if (ACTION_DENSITY_PATTERN.matcher(unquotedAction).matches()) {
                    ObjectNode warning = warnings.addObject();
                    warning.put("code", "ACTION_DENSITY");
                    warning.put("storyboardNo", storyboardNo);
                    warning.put("shotNo", shotIndex + 1);
                    warning.put("message", "动作描述可能包含多个连续节拍，请按需人工检查。");
                }
                injectSounds(shot, validatedShot, byId, submittedSounds, storyboardNo,
                    from.ordinal, to.ordinal);
                bindSoundSpeakers(context, validatedShot);
            }
            Integer limit = context.runState().get("boardMaxSeconds",Integer.class);
            int maximum = limit == null ? 15 : limit;
            if (total.compareTo(skillVersion.minimumBoardDuration()) < 0 || total.compareTo(BigDecimal.valueOf(maximum)) > 0) {
                throw validation("STORYBOARD_DURATION_OUT_OF_RANGE", storyboardNo, null, null,
                    "每个正式分镜总时长必须为 " + skillVersion.minimumBoardDuration() + " 至 " + maximum + " 秒。");
            }
            if ((limit!=null || (layout != null && !layout.freeform())) && total.stripTrailingZeros().scale() > 0) {
                throw validation("STORYBOARD_DURATION_NOT_INTEGER", storyboardNo, null, null,
                    "当前分镜各镜合计 " + total + " 秒，请按实际动作与对白调整为整数秒，单镜可为小数。");
            }
            bindExplicitVoices(context, validatedBoard);
            MaterialSet materials = resolveMaterials(context, board, index);
            if (!materialOverwrite) {
                List<Material> locked = lockedMaterials.consume(fromId + "|" + toId);
                if (!locked.isEmpty()) materials = mergeLockedMaterials(materials, locked);
            }
            ArrayNode frames = resolveVideoFrames(context, board);
            RenderedPrompt prompt = layout != null && layout.freeform()
                ? renderFreeform(validatedBoard, materials, frames, warnings)
                : render(visualStyle, validatedBoard, materials, frames, layout);
            values.add(new ValidatedStoryboard(storyboardNo, total, validatedBoard, prompt,
                materials.pending() ? "ASSET_PENDING" : "BOUND", materials));
        }
        if (expectedRequired < required.size()) {
            throw validation("SOURCE_SEGMENT_GAP", submitted.size() + 1,
                required.get(expectedRequired).segment.id(), null, "分镜未完整覆盖当前剧集正文。");
        }
        for (IndexedSegment sound : sounds) {
            if (!submittedSounds.contains(sound.segment.id())) {
                throw validation("SOUND_SEGMENT_MISSING", null, sound.segment.id(), null,
                    "对白、旁白或内心 OS 声音片段必须各归属一个镜头。");
            }
        }
        return values;
    }

    private boolean freeform(ToolExecutionContext context) {
        var layout = context.runState().get(StoryboardPromptLayout.RUN_STATE_KEY, StoryboardPromptLayout.class);
        return layout != null && layout.freeform();
    }

    private MaterialSet resolveMaterials(ToolExecutionContext context, JsonNode board, int boardIndex) {
        List<Material> materials = new ArrayList<>();
        JsonNode used = board.path("usedAssetKeys");
        for (AssetKind kind : AssetKind.values()) {
            Set<String> seen = new HashSet<>();
            JsonNode keys = used.path(kind.jsonField);
            if (keys.isArray()) {
                for (int referenceIndex = 0; referenceIndex < keys.size(); referenceIndex++) {
                    JsonNode keyNode = keys.get(referenceIndex);
                    String path = "$.storyboards[" + boardIndex + "].usedAssetKeys."
                        + kind.jsonField + "[" + referenceIndex + "]";
                    String key = keyNode.isTextual() ? keyNode.asText()
                        : keyNode.path("assetKey").asText();
                    if (!seen.add(key)) throw validation("ASSET_REFERENCE_DUPLICATE", path + ".assetKey",
                        boardIndex + 1, "同一分镜不得重复引用素材 key。");
                    String variantKey = keyNode.isObject() && keyNode.path("variantKey").isTextual()
                        ? keyNode.path("variantKey").asText() : null;
                    String role = keyNode.isObject() ? keyNode.path("role").asText() : defaultRole(kind);
                    String sourceName = keyNode.isObject() ? keyNode.path("sourceName").asText() : null;
                    materials.add(resolveKey(context, kind, key, variantKey, role, sourceName,
                        path, boardIndex + 1, referenceIndex));
                }
            }
            JsonNode unmatched = board.path("unmatchedMaterials").path(kind.jsonField);
            if (unmatched.isArray()) {
                for (int unmatchedIndex = 0; unmatchedIndex < unmatched.size(); unmatchedIndex++) {
                    JsonNode name = unmatched.get(unmatchedIndex);
                    String value = name.asText().trim();
                    if (value.isEmpty()) continue;
                    Material resolved = freeform(context) ? Material.unmatched(kind, value) : resolveExactName(context, kind, value);
                    materials.add(resolved.withSortOrder(keys.size() + unmatchedIndex));
                }
            }
        }
        return new MaterialSet(List.copyOf(materials));
    }

    private MaterialSet mergeLockedMaterials(MaterialSet proposed, List<Material> locked) {
        List<Material> merged = new ArrayList<>();
        for (AssetKind kind : AssetKind.values()) {
            List<Material> values = new ArrayList<>(proposed.materials.stream()
                .filter(material -> material.kind == kind).toList());
            for (Material lockedMaterial : locked.stream()
                .filter(material -> material.kind == kind)
                .sorted(Comparator.comparingInt(Material::sortOrder)).toList()) {
                values.removeIf(material -> material.assetId != null
                    && material.assetId.equals(lockedMaterial.assetId));
                values.add(Math.min(lockedMaterial.sortOrder, values.size()), lockedMaterial);
            }
            for (int index = 0; index < values.size(); index++) {
                merged.add(values.get(index).withSortOrder(index));
            }
        }
        return new MaterialSet(List.copyOf(merged));
    }

    private Material resolveExactName(ToolExecutionContext context, AssetKind kind, String name) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "select id, name, content_json from " + kind.table
                + " where tenant_id = ? and project_id = ? and script_id = ? and deleted_at is null order by id",
            context.tenantId(), context.projectId(), context.scriptId());
        List<Long> matches = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (name.equals(String.valueOf(row.get("name"))) || aliases(row.get("content_json")).contains(name)) {
                matches.add(((Number) row.get("id")).longValue());
            }
        }
        return matches.size() != 1
            ? Material.unmatched(kind, name)
            : resolveKey(context, kind, kind.prefix + matches.get(0));
    }

    private Set<String> aliases(Object contentJson) {
        if (contentJson == null) return Set.of();
        try {
            Set<String> values = new HashSet<>();
            for (JsonNode alias : json.readTree(String.valueOf(contentJson)).path("aliases")) {
                String value = alias.isTextual() ? alias.asText() : alias.path("name").asText();
                if (!value.isBlank()) values.add(value);
            }
            return values;
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("资产别名数据损坏。", exception);
        }
    }

    private Material resolveKey(ToolExecutionContext context, AssetKind kind, String key) {
        return resolveKey(context, kind, key, null, defaultRole(kind), null, null, null, 0);
    }

    private Material resolveKey(
        ToolExecutionContext context,
        AssetKind kind,
        String key,
        String variantKey,
        String role,
        String sourceName,
        String path,
        Integer storyboardNo,
        int sortOrder
    ) {
        if (key == null || !key.matches(Pattern.quote(kind.prefix) + "\\d+")) {
            throw validation("ASSET_KEY_INVALID", childPath(path, "assetKey"), storyboardNo,
                "素材 key 类型错误或无效：" + key);
        }
        long assetId = Long.parseLong(key.substring(kind.prefix.length()));
        List<Map<String, Object>> rows = jdbc.queryForList(
            "select id, name, content_json from " + kind.table
                + " where id = ? and tenant_id = ? and project_id = ? and script_id = ? and deleted_at is null",
            assetId, context.tenantId(), context.projectId(), context.scriptId());
        if (rows.size() != 1) throw validation("ASSET_OWNERSHIP_INVALID",
            childPath(path, "assetKey"), storyboardNo, "素材 key 不属于当前剧本：" + key);
        Map<String, Object> row = rows.get(0);
        Long variantId = null;
        if ("PROP".equals(kind.assetType)) {
            var production = new com.antshorttv.script.PropProductionService(jdbc,json);
            if (!production.policy(context.tenantId(),context.projectId(),assetId).isEmpty()) {
                Long requested = variantKey != null && variantKey.matches("v_\\d+") ? Long.parseLong(variantKey.substring(2)) : null;
                if(variantKey!=null && !variantKey.isBlank() && requested==null)
                    throw validation("VARIANT_KEY_INVALID",childPath(path,"variantKey"),storyboardNo,"视觉形象 key 无效。");
                var target=production.target(context.tenantId(),context.projectId(),assetId,requested,context.episodeId());
                Long mapped=target.unresolved()||target.scene()?null:target.variantId();
                String name=String.valueOf(row.get("name"));
                String version=mapped==null?null:jdbc.queryForObject("select name from asset_visual_variant where tenant_id=? and project_id=? and asset_id=? and id=? and deleted_at is null",String.class,context.tenantId(),context.projectId(),target.assetId(),mapped);
                return new Material(kind,key,assetId,mapped,name,version,role==null||role.isBlank()?defaultRole(kind):role,
                    sourceName==null||sourceName.isBlank()?name:sourceName,target.scene()?"SCENE_INCLUDED":variantUsable(mapped)?"RESOLVED":"ASSET_PENDING","AI",false,sortOrder,context.userId());
            }
        }
        if (variantKey != null && !variantKey.isBlank()) {
            if (!variantKey.matches("v_\\d+")) throw validation("VARIANT_KEY_INVALID",
                childPath(path, "variantKey"), storyboardNo, "视觉形象 key 无效：" + variantKey);
            long requestedVariantId = Long.parseLong(variantKey.substring(2));
            variantId = firstLong("""
                select id from asset_visual_variant
                 where id=? and tenant_id=? and project_id=? and asset_type=? and asset_id=?
                   and deleted_at is null
                """, requestedVariantId, context.tenantId(), context.projectId(), kind.assetType, assetId);
            if (variantId == null) throw validation("VARIANT_OWNERSHIP_INVALID",
                childPath(path, "variantKey"), storyboardNo,
                "视觉形象 key 不属于所选素材：" + variantKey);
        }
        if (variantId == null && freeform(context)) {
            var variants = jdbc.queryForList("""
                select id from asset_visual_variant where tenant_id=? and project_id=? and asset_type=?
                and asset_id=? and deleted_at is null limit 2
                """, Long.class, context.tenantId(), context.projectId(), kind.assetType, assetId);
            if (variants.size() > 1) throw validation("VARIANT_AMBIGUOUS", childPath(path, "variantKey"),
                storyboardNo, "素材存在多个形象，请明确指定 variantKey：" + key);
            if (!variants.isEmpty()) variantId = variants.get(0);
        }
        if (variantId == null) variantId = firstLong("""
            select variant.id
              from asset_visual_variant_episode binding
              join asset_visual_variant variant on variant.id = binding.variant_id
             where binding.tenant_id = ? and binding.project_id = ? and binding.script_id = ?
               and binding.episode_id = ? and binding.asset_type = ? and binding.asset_id = ?
               and binding.retired_at is null and variant.deleted_at is null
             order by binding.is_preferred desc, binding.id desc limit 1
            """, context.tenantId(), context.projectId(), context.scriptId(), context.episodeId(), kind.assetType, assetId);
        if (variantId == null) {
            variantId = firstLong("""
                select id from asset_visual_variant
                 where tenant_id = ? and project_id = ? and asset_type = ? and asset_id = ?
                   and deleted_at is null and is_primary = true
                 order by id desc limit 1
                """, context.tenantId(), context.projectId(), kind.assetType, assetId);
        }
        String variantName = variantId == null ? null : jdbc.queryForObject(
            "select name from asset_visual_variant where id = ?", String.class, variantId);
        String name = String.valueOf(row.get("name"));
        return new Material(kind, key, assetId, variantId, name, variantName,
            role == null || role.isBlank() ? defaultRole(kind) : role,
            sourceName == null || sourceName.isBlank() ? name : sourceName,
            variantUsable(variantId) ? "RESOLVED" : "ASSET_PENDING",
            "AI", false, sortOrder, context.userId());
    }

    private boolean variantUsable(Long variantId) {
        if (variantId == null) return false;
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select generation_status,current_image_result_id,current_image_url
              from asset_visual_variant where id=? and deleted_at is null
            """, variantId);
        if (rows.size() != 1) return false;
        Map<String, Object> row = rows.get(0);
        String url = row.get("current_image_url") == null ? null
            : String.valueOf(row.get("current_image_url"));
        return "COMPLETED".equals(row.get("generation_status"))
            && (row.get("current_image_result_id") != null || url != null && !url.isBlank());
    }

    private String defaultRole(AssetKind kind) {
        return kind == AssetKind.SCENE ? "MAIN" : "VISIBLE";
    }

    private ArrayNode resolveVideoFrames(ToolExecutionContext context, JsonNode board) {
        ArrayNode frames = json.createArrayNode();
        if (!board.has("videoFrameIds")) return frames;
        JsonNode ids = board.get("videoFrameIds");
        if (!ids.isArray() || ids.size() > 9) throw invalid("视频帧引用必须为最多9项的ID数组。");
        if (!ids.isEmpty() && !com.antshorttv.rbac.MenuAuthorization.allows(context.permissions(), "AI_IMAGE_TASK:VIEW"))
            throw invalid("当前执行无权引用视频帧。");
        Set<Long> seen = new HashSet<>();
        for (JsonNode value : ids) {
            if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1 || !seen.add(value.asLong()))
                throw invalid("视频帧ID无效或重复。");
            List<String> names = jdbc.query("""
                select s.episode_no,s.shot_no,f.source_video_result_id,f.frame_time_seconds
                  from ai_image_result r
                  join video_frame_capture f on f.image_result_id=r.id and f.tenant_id=r.tenant_id and f.project_id=r.project_id
                  join storyboard s on s.id=f.storyboard_id and s.tenant_id=r.tenant_id and s.project_id=r.project_id
                 where r.id=? and r.tenant_id=? and r.project_id=? and r.target_type='VIDEO_FRAME' and r.target_id=f.storyboard_id
                   and r.status='ACTIVE' and r.storage_path is not null and r.storage_path<>''
                """, (rs, row) -> "EP" + rs.getInt("episode_no") + " · 分镜 " + rs.getInt("shot_no")
                    + " · 视频版本 #" + rs.getLong("source_video_result_id") + " · "
                    + rs.getBigDecimal("frame_time_seconds").stripTrailingZeros().toPlainString() + "s",
                value.asLong(), context.tenantId(), context.projectId());
            if (names.size() != 1) throw invalid("视频帧不存在、已失效或不属于当前项目。");
            frames.addObject().put("type", "mention").put("mediaType", "IMAGE").put("sourceType", "VIDEO_FRAME")
                .put("sourceId", value.asLong()).put("displayName", names.get(0));
        }
        return frames;
    }

    private RenderedPrompt render(String visualStyle, JsonNode board, MaterialSet materialSet, ArrayNode frames,
                                  StoryboardPromptLayout layout) {
        ObjectNode document = json.createObjectNode();
        document.put("version", 3);
        ArrayNode nodes = document.putArray("nodes");
        StringBuilder text = new StringBuilder();
        boolean compact = layout != null;
        if (compact) {
            text.append("素材绑定：\n");
        } else {
            text.append("画风: ").append(visualStyle).append('\n');
            text.append(FIXED_MEDIA_CONSTRAINT).append("\n\n### 素材引用\n\n");
        }
        appendReferences(text, materialSet.materials, AssetKind.CHARACTER, compact ? "" : "【人物】\n");
        appendReferences(text, materialSet.materials, AssetKind.SCENE, compact ? "" : "【场景】\n");
        appendReferences(text, materialSet.materials, AssetKind.PROP, compact ? "" : "【道具】\n");
        int nodeOffset = 0;
        if (!frames.isEmpty()) {
            text.append("【视频帧】\n");
            addMentionNodes(nodes, text.toString(), materialSet.materials);
            for (JsonNode frame : frames) {
                nodes.add(frame);
                addText(nodes, "\n");
                text.append('<').append(frame.path("displayName").asText()).append(">\n");
            }
            nodeOffset = text.length();
        }
        text.append("\n### 画面描写\n\n分镜场景设定在： ");
        materialSet.materials.stream().filter(m -> m.kind == AssetKind.SCENE)
            .forEach(m -> text.append(m.name).append(' '));
        text.append("\n\n时间： ").append(optionalText(board, "time"));
        text.append("\n灯光： ").append(optionalText(board, "lighting"));
        if (compact) text.append("\n画风：").append(visualStyle).append("\n");
        else text.append("\n分镜具体动作描述：\n");
        for (JsonNode shot : board.path("shots")) {
            text.append("镜头").append(shot.path("shotNo").asInt()).append(compact ? "（" : " ");
            addMentionNodes(nodes, text.substring(nodeOffset), materialSet.materials);
            nodes.addObject().put("type", "duration").put("shotId", shot.path("shotId").asText())
                .put("seconds", shot.path("durationSeconds").decimalValue());
            text.append(formatDuration(shot.path("durationSeconds").decimalValue())).append('s');
            nodeOffset = text.length();
            if (compact) text.append('）');
            String action = requiredText(shot, "action");
            text.append('\n')
                .append("[站位] ").append(requiredText(shot, "positioning")).append("\n")
                .append("[动作] ").append(action);
            for (String field : List.of("performance", "emotion", "camera")) {
                String value = optionalText(shot, field);
                if (value.isBlank()) continue;
                if (compact) {
                    if (!action.contains(value)) text.append(' ').append(value);
                } else text.append("\n[").append(switch (field) {
                    case "performance" -> "表演";
                    case "emotion" -> "情绪";
                    default -> "运镜";
                }).append("] ").append(value);
            }
            for (JsonNode segment : shot.path("soundSegments")) {
                String sound = segment.path("text").asText();
                String kind = segment.path("kind").asText();
                if (!sound.isBlank()) {
                    text.append(compact ? "\n" : "\n[声音] ");
                    addMentionNodes(nodes, text.substring(nodeOffset), materialSet.materials);
                    ObjectNode dialogueNode = nodes.addObject().put("type", "dialogue").put("shotId", shot.path("shotId").asText())
                        .put("sourceSegmentId", segment.path("sourceSegmentId").asText())
                        .put("kind", kind).put("text", sound);
                    for (String field : List.of("speakerId", "speakerName", "voiceMode", "speakerResolution", "voice")) {
                        if (segment.has(field)) dialogueNode.set(field, segment.get(field));
                    }
                    text.append(switch (kind) {
                        case "DIALOGUE" -> compact ? "[对白] " : "对白：";
                        case "NARRATION" -> compact ? "[旁白 VO] " : "旁白 VO：";
                        default -> compact ? "[内心 OS] " : "内心 OS：";
                    }).append(sound);
                    nodeOffset = text.length();
                }
            }
            text.append("\n\n");
        }
        if (compact) {
            addMentionNodes(nodes, text.substring(nodeOffset), materialSet.materials);
            String constraints = "贯穿约束词：\n" + layout.constraints();
            text.append(constraints);
            addText(nodes, constraints);
        } else {
            text.append("### 约束词\n【保持一致】\n").append(FIXED_CONSISTENCY_CONSTRAINT);
            addMentionNodes(nodes, text.substring(nodeOffset), materialSet.materials);
        }
        return new RenderedPrompt(text.toString(), document);
    }

    private static final Pattern RESERVED_TEXT = Pattern.compile(
        "(?i)https?://|(?:图片|视频|音频|image|video|audio)\\s*\\d+|\\[\\[\\s*REF\\s*:|素材绑定\\s*[：:]|\\b[cspv]_\\d+\\b");

    private String creativeText(JsonNode value) {
        if (!value.isTextual() || value.textValue().length() > 4000 || RESERVED_TEXT.matcher(value.textValue()).find())
            throw invalid("正文必须为普通文字，不能自行填写素材绑定、网址、素材键或附件编号。");
        return value.textValue();
    }

    private RenderedPrompt renderFreeform(ObjectNode board, MaterialSet materials, ArrayNode frames, ArrayNode warnings) {
        board.put("freeform", true);
        var document = json.createObjectNode().put("version", 3).put("freeform", true);
        var nodes = document.putArray("nodes");
        Map<String, Material> bindings = new LinkedHashMap<>();
        addText(nodes, "素材绑定：\n");
        for (var kind : AssetKind.values()) {
            boolean first = true;
            for (var material : materials.materials) {
                if (material.kind != kind) continue;
                addText(nodes, first ? switch (kind) {
                    case CHARACTER -> "人物：";
                    case SCENE -> "场景：";
                    case PROP -> "道具：";
                } : "、");
                first = false;
                if (material.assetId != null && bindings.put(kind.prefix + material.assetId, material) != null)
                    throw invalid("同一素材只能绑定一个形象，请拆分分镜。");
                appendFreeMaterial(nodes, material);
            }
            if (!first) addText(nodes, "\n");
        }
        for (JsonNode frame : frames) {
            nodes.add(frame);
            addText(nodes, "\n");
        }
        addText(nodes, "\n");
        if (board.has("opening")) addText(nodes, creativeText(board.get("opening")) + "\n");
        int number = board.path("storyboardNo").asInt();
        for (var shot : board.path("shots")) {
            int n = shot.path("shotNo").asInt();
            String path = "$.storyboards[" + (number - 1) + "].shots[" + (n - 1) + "].content";
            addText(nodes, "镜头 " + n + "（");
            nodes.addObject().put("type", "duration").put("shotId", shot.path("shotId").asText())
                .put("seconds", shot.path("durationSeconds").decimalValue());
            addText(nodes, "）\n");
            int start = nodes.size();
            int spoken = 0;
            var sounds = shot.path("soundSegments");
            var parts = shot.path("content");
            if (!parts.isArray() || parts.isEmpty() || parts.size() > 200)
                throw validation("CONTENT_INVALID", path, number, "请提交非空镜头正文。");
            StringBuilder ordinary = new StringBuilder();
            for (var part : parts) {
                if (!part.isObject() || part.size() != 1)
                    throw validation("CONTENT_INVALID", path, number, "正文每项只能有一个键。");
                if (part.has("text")) {
                    String text = creativeText(part.get("text"));
                    ordinary.append(text);
                    addText(nodes, text);
                } else if (part.has("assetKey")) {
                    var material = bindings.get(part.path("assetKey").asText());
                    if (material == null) throw validation("CONTENT_ASSET_INVALID", path, number, "正文素材不在本条绑定清单中。");
                    appendFreeMaterial(nodes, material);
                } else if (part.has("soundId")) {
                    var sound = sounds.path(spoken++);
                    if (sound.isMissingNode() || !sound.path("sourceSegmentId").equals(part.get("soundId")))
                        throw validation("CONTENT_SOUND_INVALID", path, number, "原文人声须在本镜按序各引用一次。");
                    ObjectNode dialogue = sound.deepCopy();
                    nodes.add(dialogue.put("type", "dialogue").put("shotId", shot.path("shotId").asText()));
                } else throw validation("CONTENT_INVALID", path, number, "正文只允许文字、素材或人声。");
            }
            if (spoken != sounds.size()) throw validation("CONTENT_SOUND_MISSING", path, number, "本镜缺少原文人声。");
            String body = plainContent(nodes, start);
            if (body.isBlank()) throw validation("CONTENT_EMPTY", path, number, "镜头正文不能为空。");
            for (var m : bindings.values()) {
                if (m.kind == AssetKind.CHARACTER && ordinary.indexOf(m.name) >= 0)
                    warnings.addObject().put("code", "PLAIN_CHARACTER_NAME").put("storyboardNo", number)
                        .put("shotNo", n).put("message", "请复核未标注的人名：" + m.name);
            }
            // Legacy list summaries only; the editor reads the ordered document.
            ((ObjectNode) shot).put("action", body);
            addText(nodes, "\n\n");
        }
        if (board.has("ending")) addText(nodes, creativeText(board.get("ending")));
        return new RenderedPrompt(plainContent(nodes, 0), document);
    }

    private void appendFreeMaterial(ArrayNode nodes, Material material) {
        if (material.variantId == null) addText(nodes, material.name);
        else addFormalMention(nodes, material);
    }

    private String plainContent(ArrayNode nodes, int start) {
        var text = new StringBuilder();
        for (int i = start; i < nodes.size(); i++) {
            var node = nodes.get(i);
            text.append(switch (node.path("type").asText()) {
                case "mention" -> node.path("displayName").asText();
                case "duration" -> formatDuration(node.path("seconds").decimalValue()) + "s";
                default -> node.path("text").asText();
            });
        }
        return text.toString();
    }

    private void appendReferences(StringBuilder text, List<Material> materials, AssetKind kind, String heading) {
        List<Material> filtered = materials.stream().filter(m -> m.kind == kind).toList();
        if (filtered.isEmpty()) return;
        text.append(heading);
        for (Material material : filtered) {
            String target = material.variantName == null || material.variantName.isBlank()
                ? material.name : material.variantName;
            text.append('<').append(material.name).append('>');
            switch (kind) {
                case CHARACTER -> text.append("对应").append(material.name).append("，只采用外貌、发型和服装。\n");
                case SCENE -> text.append("参考").append(material.name).append("，只采用空间布局、建筑和光线，不采用图中人物。\n");
                case PROP -> text.append("对应").append(target).append("，只采用结构、材质和颜色。\n");
            }
        }
    }

    private void addMentionNodes(ArrayNode nodes, String text, List<Material> materials) {
        List<Material> bound = materials.stream().filter(m -> m.variantId != null)
            .sorted(Comparator.comparingInt((Material m) -> m.name.length()).reversed()).toList();
        int cursor = 0;
        while (cursor < text.length()) {
            int next = text.length();
            Material match = null;
            for (Material candidate : bound) {
                int at = text.indexOf(candidate.name, cursor);
                if (at >= 0 && at < next) {
                    next = at;
                    match = candidate;
                }
            }
            if (match == null) {
                addText(nodes, text.substring(cursor));
                break;
            }
            addText(nodes, text.substring(cursor, next));
            addFormalMention(nodes, match);
            cursor = next + match.name.length();
        }
    }

    private void addFormalMention(ArrayNode nodes, Material match) {
            ObjectNode mention = nodes.addObject();
            mention.put("type", "mention");
            mention.put("mediaType", "IMAGE");
            mention.put("sourceType", "ASSET_VISUAL_VARIANT");
            mention.put("sourceId", match.variantId);
            mention.put("assetType", match.kind.assetType);
            mention.put("assetId", match.assetId);
            mention.put("variantId", match.variantId);
            mention.put("displayName", match.name);
            mention.put("bindingSource", "FORMAL");
    }

    private void addText(ArrayNode nodes, String value) {
        if (!value.isEmpty()) nodes.addObject().put("type", "text").put("text", value);
    }

    private LockedMaterialSnapshot loadLockedMaterials(ToolExecutionContext context) {
        List<Map<String, Object>> boards = jdbc.queryForList("""
            select id,shot_plan_json from storyboard
             where tenant_id=? and project_id=? and episode_id=? and deleted_at is null
             order by storyboard_no,id
            """, context.tenantId(), context.projectId(), context.episodeId());
        List<Long> storyboardIds = boards.stream()
            .map(row -> ((Number) row.get("id")).longValue()).toList();
        if (storyboardIds.isEmpty()) return new LockedMaterialSnapshot(Map.of(), List.of());
        Map<Long, String> ranges = new HashMap<>();
        for (Map<String, Object> board : boards) {
            try {
                JsonNode plan = board.get("shot_plan_json") == null ? null
                    : json.readTree(String.valueOf(board.get("shot_plan_json")));
                if (plan != null && plan.path("sourceFrom").isTextual()
                    && plan.path("sourceTo").isTextual()) {
                    ranges.put(((Number) board.get("id")).longValue(),
                        plan.path("sourceFrom").asText() + "|" + plan.path("sourceTo").asText());
                }
            } catch (JsonProcessingException ignored) {
                // Historical malformed plans cannot be matched safely and are intentionally skipped.
            }
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(storyboardIds.size(), "?"));
        List<Object> arguments = new ArrayList<>(List.of(context.tenantId(), context.projectId()));
        arguments.addAll(storyboardIds);
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select reference.storyboard_id,reference.asset_type,reference.asset_id,reference.variant_id,
                   reference.reference_role,reference.sort_order,reference.resolution_status,
                   reference.source_name,reference.created_by,
                   coalesce(character_asset_row.name,scene.name,prop.name,reference.source_name) asset_name,
                   variant.name variant_name
              from storyboard_asset_reference reference
              left join character_asset character_asset_row on reference.asset_type='CHARACTER'
                and character_asset_row.id=reference.asset_id
              left join scene_asset scene on reference.asset_type='SCENE' and scene.id=reference.asset_id
              left join prop_asset prop on reference.asset_type='PROP' and prop.id=reference.asset_id
              left join asset_visual_variant variant on variant.id=reference.variant_id
             where reference.tenant_id=? and reference.project_id=? and reference.retired_at is null
               and reference.locked_by_user=true and reference.storyboard_id in (%s)
             order by reference.storyboard_id,reference.asset_type,reference.sort_order,reference.id
            """.formatted(placeholders), arguments.toArray());
        Map<String, List<Material>> byRange = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String range = ranges.get(((Number) row.get("storyboard_id")).longValue());
            if (range == null) continue;
            AssetKind kind = AssetKind.valueOf(String.valueOf(row.get("asset_type")));
            Long assetId = row.get("asset_id") instanceof Number number ? number.longValue() : null;
            Long variantId = row.get("variant_id") instanceof Number number ? number.longValue() : null;
            String key = assetId == null ? null : kind.prefix + assetId;
            Material material = new Material(kind, key, assetId, variantId,
                String.valueOf(row.get("asset_name")),
                row.get("variant_name") == null ? null : String.valueOf(row.get("variant_name")),
                String.valueOf(row.get("reference_role")),
                row.get("source_name") == null ? null : String.valueOf(row.get("source_name")),
                String.valueOf(row.get("resolution_status")), "MANUAL", true,
                ((Number) row.get("sort_order")).intValue(),
                ((Number) row.get("created_by")).longValue());
            byRange.computeIfAbsent(range, ignored -> new ArrayList<>()).add(material);
        }
        return new LockedMaterialSnapshot(byRange, storyboardIds);
    }

    private ArrayNode lockCarryWarnings(LockedMaterialSnapshot snapshot, boolean materialOverwrite) {
        ArrayNode warnings = json.createArrayNode();
        if (materialOverwrite) return warnings;
        for (String range : snapshot.unmatchedRanges()) {
            ObjectNode warning = warnings.addObject();
            warning.put("code", "MANUAL_LOCK_NOT_CARRIED");
            warning.put("sourceRange", range);
            warning.put("message", "旧分镜的手工锁定素材无法与新分镜安全匹配，未自动附加。");
        }
        return warnings;
    }

    private void insertReferences(
        ToolExecutionContext context,
        long storyboardId,
        MaterialSet materials,
        LocalDateTime now
    ) {
        List<StoryboardAssetReferenceEntity> entities = new ArrayList<>();
        for (Material material : materials.materials) {
            StoryboardAssetReferenceEntity entity = new StoryboardAssetReferenceEntity();
            entity.assetType = material.kind.assetType;
            entity.assetId = material.assetId;
            entity.variantId = material.variantId;
            entity.referenceRole = material.role;
            entity.sortOrder = material.sortOrder;
            entity.resolutionStatus = material.resolutionStatus;
            entity.sourceType = material.sourceType;
            entity.sourceName = material.sourceName;
            entity.lockedByUser = material.lockedByUser;
            entity.generatedByRunId = "AI".equals(material.sourceType) ? context.agentRunId() : null;
            entity.createdBy = material.createdBy == null ? context.userId() : material.createdBy;
            entities.add(entity);
        }
        referenceRepository.insertNew(context.tenantId(), context.projectId(), storyboardId, entities, now);
    }

    private void refreshVideoBackedBoard(long id, ValidatedStoryboard board) {
        JsonNode shots = board.plan.path("shots");
        String actions = joinField(shots, "action");
        jdbc.update("""
            update storyboard set shot_no=?, storyboard_no=?, shot_type=?, visual_description=?, characters=?,
                   actions=?, dialogue=?, scene=?, props=?, duration_seconds=?, video_prompt=?, shot_plan_json=?,
                   prompt_document_json=?, material_binding_status=?, updated_at=now()
             where id=? and deleted_at is null
            """, board.storyboardNo, board.storyboardNo, actionPrefix(shots.get(0).path("action").asText()), actions,
            blankToNull(joinedNames(board.materials.materials, AssetKind.CHARACTER)), actions,
            blankToNull(joinSounds(shots)), blankToNull(joinedNames(board.materials.materials, AssetKind.SCENE)),
            blankToNull(joinedNames(board.materials.materials, AssetKind.PROP)),
            board.total.setScale(0, RoundingMode.HALF_UP).intValueExact(), board.prompt.plainText,
            write(board.plan), write(board.prompt.document), board.materialStatus, id);
    }

    private long insert(ToolExecutionContext context, Episode episode, ValidatedStoryboard board) {
        JsonNode firstShot = board.plan.path("shots").get(0);
        String characters = joinedNames(board.materials.materials, AssetKind.CHARACTER);
        String scenes = joinedNames(board.materials.materials, AssetKind.SCENE);
        String props = joinedNames(board.materials.materials, AssetKind.PROP);
        String actions = joinField(board.plan.path("shots"), "action");
        String dialogue = joinSounds(board.plan.path("shots"));
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                insert into storyboard
                  (tenant_id, project_id, script_id, episode_id, episode_no, shot_no, storyboard_no,
                   shot_type, visual_description, characters, actions, dialogue, scene, props,
                   duration_seconds, video_prompt, shot_plan_json, prompt_document_json,
                   source_fingerprint, generated_by_run_id, material_binding_status, status,
                   created_by, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, now(), now())
                """, Statement.RETURN_GENERATED_KEYS);
            int i = 1;
            statement.setLong(i++, context.tenantId());
            statement.setLong(i++, context.projectId());
            statement.setLong(i++, context.scriptId());
            statement.setLong(i++, context.episodeId());
            statement.setInt(i++, episode.episodeNo);
            statement.setInt(i++, board.storyboardNo);
            statement.setInt(i++, board.storyboardNo);
            statement.setString(i++, actionPrefix(firstShot.path("action").asText()));
            statement.setString(i++, actions);
            statement.setString(i++, blankToNull(characters));
            statement.setString(i++, actions);
            statement.setString(i++, blankToNull(dialogue));
            statement.setString(i++, blankToNull(scenes));
            statement.setString(i++, blankToNull(props));
            statement.setInt(i++, board.total.setScale(0, RoundingMode.HALF_UP).intValueExact());
            statement.setString(i++, board.prompt.plainText);
            statement.setString(i++, write(board.plan));
            statement.setString(i++, write(board.prompt.document));
            statement.setString(i++, episode.fingerprint);
            statement.setLong(i++, context.agentRunId());
            statement.setString(i++, board.materialStatus);
            statement.setLong(i, context.userId());
            return statement;
        }, keys);
        Number key = keys.getKey();
        if (key == null) throw new IllegalStateException("未生成分镜 ID。");
        return key.longValue();
    }

    private Episode lockEpisode(ToolExecutionContext context) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select id, episode_no, content_fingerprint from script_episode
             where id = ? and tenant_id = ? and project_id = ? and script_id = ?
               and status = 'ACTIVE' and retired_at is null for update
            """, context.episodeId(), context.tenantId(), context.projectId(), context.scriptId());
        if (rows.size() != 1) throw invalid("当前正式剧集不存在或已退役。");
        return new Episode(((Number) rows.get(0).get("episode_no")).intValue(),
            String.valueOf(rows.get(0).get("content_fingerprint")));
    }

    private String projectVisualStyle(ToolExecutionContext context) {
        List<String> values = jdbc.queryForList("""
            select visual_style from project where id = ? and tenant_id = ? and deleted_at is null
            """, String.class, context.projectId(), context.tenantId());
        if (values.isEmpty() || values.get(0) == null || values.get(0).isBlank()) {
            throw invalid("项目未设置画风，无法生成正式分镜提示词。");
        }
        return values.get(0).trim();
    }

    private void requireTrustedScope(ToolExecutionContext context) {
        if (context == null || context.tenantId() == null || context.userId() == null
            || context.projectId() == null || context.scriptId() == null || context.episodeId() == null
            || context.agentRunId() == null || context.executionId() == null || context.attemptId() == null
            || context.executionVersion() == null) {
            throw invalid("保存分镜缺少可信执行作用域。");
        }
        Long episodeId = context.runState().require("currentEpisodeId", Long.class);
        Long scriptId = context.runState().require("currentEpisodeScriptId", Long.class);
        if (!episodeId.equals(context.episodeId()) || !scriptId.equals(context.scriptId())) {
            throw invalid("分镜保存作用域与本次读取的剧集不一致。");
        }
    }

    @SuppressWarnings("unchecked")
    private List<EpisodeSourceSegment> trustedSegments(ToolExecutionContext context) {
        List<?> values = context.runState().require("currentEpisodeSourceSegments", List.class);
        if (values.isEmpty() || values.stream().anyMatch(value -> !(value instanceof EpisodeSourceSegment))) {
            throw validation("SOURCE_SEGMENTS_UNAVAILABLE", null, null, null,
                "当前剧集缺少可信来源片段，请重新读取后生成。");
        }
        return (List<EpisodeSourceSegment>) values;
    }

    private IndexedSegment requireSegment(
        Map<String, IndexedSegment> byId, String id, Integer storyboardNo
    ) {
        IndexedSegment segment = byId.get(id);
        if (segment == null) {
            throw validation("SOURCE_SEGMENT_UNKNOWN", storyboardNo, null, id,
                "分镜引用了未知的来源片段：" + id);
        }
        return segment;
    }

    private void injectSounds(
        JsonNode submittedShot,
        ObjectNode validatedShot,
        Map<String, IndexedSegment> byId,
        Set<String> submittedSounds,
        int storyboardNo,
        int rangeFrom,
        int rangeTo
    ) {
        Map<String, List<String>> values = new LinkedHashMap<>();
        ArrayNode soundSegments = validatedShot.putArray("soundSegments");
        JsonNode ids = submittedShot.path("soundSegmentIds");
        if (ids.isArray()) {
            for (JsonNode idNode : ids) {
                String id = idNode.asText();
                IndexedSegment indexed = requireSegment(byId, id, storyboardNo);
                if (!isSound(indexed.segment.type())) {
                    throw validation("SOUND_SEGMENT_TYPE_INVALID", storyboardNo, null, id,
                        "镜头声音引用必须是对白、旁白或内心 OS 片段。");
                }
                if (indexed.ordinal < rangeFrom || indexed.ordinal > rangeTo) {
                    throw validation("SOUND_SEGMENT_OUT_OF_RANGE", storyboardNo, null, id,
                        "镜头声音引用不属于当前分镜来源范围。");
                }
                if (!submittedSounds.add(id)) {
                    throw validation("SOUND_SEGMENT_DUPLICATE", storyboardNo, null, id,
                        "同一声音片段不得重复归属多个镜头。");
                }
                values.computeIfAbsent(soundField(indexed.segment.type()), ignored -> new ArrayList<>())
                    .add(indexed.segment.text());
                soundSegments.addObject().put("sourceSegmentId", id)
                    .put("kind", indexed.segment.type().name()).put("text", indexed.segment.text());
            }
        }
        values.forEach((field, lines) -> validatedShot.put(field, String.join("\n", lines)));
    }

    private void bindSoundSpeakers(ToolExecutionContext context, ObjectNode shot) {
        if (shot.path("soundSegments").isEmpty()) return;
        var characters = jdbc.queryForList("""
            select id,name,content_json from character_asset
             where tenant_id=? and project_id=? and script_id=? and deleted_at is null
               and merge_target_id is null
            """, context.tenantId(), context.projectId(), context.scriptId());
        for (JsonNode value : shot.path("soundSegments")) {
            ObjectNode sound = (ObjectNode) value;
            var prefix = Pattern.compile("^([^\\r\\n:：]{1,80})[：:]\\s*(.+)$").matcher(sound.path("text").asText().strip());
            if (!prefix.matches()) { sound.put("speakerResolution", "UNCONFIRMED"); continue; }
            String name = prefix.group(1).strip();
            var matches = matchingSpeakers(characters, name);
            if (matches.isEmpty()) {
                String withoutNotes = StoryboardSpeakerPrefix.withoutTrailingNotes(name);
                if (!withoutNotes.isEmpty() && !withoutNotes.equals(name)) {
                    matches = matchingSpeakers(characters, withoutNotes);
                }
                String speaker = StoryboardSpeakerPrefix.speakerName(name, sound.path("kind").asText());
                if (matches.isEmpty() && !speaker.isBlank() && !speaker.equals(withoutNotes)) {
                    matches = matchingSpeakers(characters, speaker);
                }
            }
            if (matches.size() != 1) {
                sound.put("speakerResolution", matches.isEmpty() ? "UNCONFIRMED" : "AMBIGUOUS");
                continue;
            }
            sound.put("speakerId", ((Number) matches.get(0).get("id")).longValue())
                .put("speakerName", String.valueOf(matches.get(0).get("name")))
                .put("voiceMode", "INHERIT").put("speakerResolution", "RESOLVED");
        }
    }

    private List<Map<String, Object>> matchingSpeakers(List<Map<String, Object>> characters, String name) {
        return characters.stream().filter(row -> name.equals(row.get("name"))
            || aliases(row.get("content_json")).contains(name)).toList();
    }

    private void bindExplicitVoices(ToolExecutionContext context, ObjectNode board) {
        JsonNode references = board.path("voiceReferences");
        if (references.isMissingNode()) return;
        if (!references.isArray() || references.size() > 100) throw invalid("音色引用列表无效。");
        Map<String, ObjectNode> sounds = new LinkedHashMap<>();
        for (JsonNode shot : board.path("shots")) {
            for (JsonNode sound : shot.path("soundSegments"))
                sounds.put(sound.path("sourceSegmentId").asText(), (ObjectNode) sound);
        }
        Set<String> selected = new HashSet<>();
        Map<Long, String> speakerVoices = new HashMap<>();
        for (JsonNode reference : references) {
            if (!reference.isObject()) throw invalid("音色引用必须是对象。");
            reference.fieldNames().forEachRemaining(field -> {
                if (!Set.of("sourceSegmentId", "resourceType", "resourceId").contains(field))
                    throw invalid("音色引用包含不支持的字段。");
            });
            String segment = reference.path("sourceSegmentId").asText();
            ObjectNode sound = sounds.get(segment);
            if (sound == null || !selected.add(segment) || !sound.hasNonNull("speakerId"))
                throw invalid("音色引用必须对应本分镜唯一且说话角色明确的原文声音片段。");
            if (!reference.path("resourceType").isTextual() || !reference.path("resourceId").isIntegralNumber()
                || !reference.path("resourceId").canConvertToLong() || reference.path("resourceId").asLong() < 1)
                throw invalid("音色引用资源身份无效。");
            ObjectNode query = json.createObjectNode();
            query.set("resourceType", reference.get("resourceType"));
            query.set("resourceId", reference.get("resourceId"));
            JsonNode candidates = voiceCatalog.search(context, query).path("items");
            if (candidates.size() != 1) throw invalid("音色不存在、已失效或不属于当前授权项目。");
            String identity = reference.path("resourceType").asText() + ":" + reference.path("resourceId").asLong();
            String previous = speakerVoices.putIfAbsent(sound.path("speakerId").asLong(), identity);
            if (previous != null && !previous.equals(identity)) throw invalid("同一说话角色不能指定冲突音色。");
            sound.put("voiceMode", "EXPLICIT");
            sound.set("voice", candidates.get(0).deepCopy());
        }
    }

    private boolean isSound(SourceSegmentType type) {
        return type == SourceSegmentType.DIALOGUE
            || type == SourceSegmentType.NARRATION
            || type == SourceSegmentType.INNER_OS;
    }

    private String soundField(SourceSegmentType type) {
        return switch (type) {
            case DIALOGUE -> "dialogue";
            case NARRATION -> "narration";
            case INNER_OS -> "innerOs";
            default -> throw new IllegalArgumentException("非声音来源片段：" + type);
        };
    }

    private WorkflowToolValidationException validation(
        String code,
        Integer storyboardNo,
        String expectedSegmentId,
        String actualSegmentId,
        String message
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("validationCode", code);
        details.put("severity", StoryboardValidationResult.classify(code).name());
        if (storyboardNo != null) details.put("storyboardNo", storyboardNo);
        if (expectedSegmentId != null) details.put("expectedSegmentId", expectedSegmentId);
        if (actualSegmentId != null) details.put("actualSegmentId", actualSegmentId);
        return new WorkflowToolValidationException(message, details);
    }

    private WorkflowToolValidationException validation(
        String code, String jsonPath, Integer storyboardNo, String message
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("validationCode", code);
        details.put("severity", StoryboardValidationResult.classify(code).name());
        if (jsonPath != null) details.put("jsonPath", jsonPath);
        if (storyboardNo != null) details.put("storyboardNo", storyboardNo);
        return new WorkflowToolValidationException(message, details);
    }

    private String childPath(String path, String field) {
        return path == null ? null : path + "." + field;
    }

    private String requiredText(JsonNode node, String field) {
        String value = optionalText(node, field);
        if (value.isBlank()) throw invalid("缺少必填字段：" + field);
        return value;
    }

    private String optionalText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText().trim() : "";
    }

    private String joinedNames(List<Material> values, AssetKind kind) {
        return String.join("、", values.stream().filter(value -> value.kind == kind).map(value -> value.name).toList());
    }

    private String joinField(JsonNode values, String field) {
        List<String> texts = new ArrayList<>();
        values.forEach(value -> texts.add(value.path(field).asText()));
        return String.join("\n", texts);
    }

    private String joinSounds(JsonNode shots) {
        List<String> texts = new ArrayList<>();
        shots.forEach(shot -> List.of("dialogue", "narration", "innerOs").forEach(field -> {
            String value = optionalText(shot, field);
            if (!value.isBlank()) texts.add(value);
        }));
        return String.join("\n", texts);
    }

    private String actionPrefix(String action) {
        int separator = action.indexOf('|');
        return separator > 0 ? action.substring(0, separator) : null;
    }

    private String formatDuration(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private Long firstLong(String sql, Object... args) {
        List<Long> values = jdbc.queryForList(sql, Long.class, args);
        return values.isEmpty() ? null : values.get(0);
    }

    private String write(JsonNode value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("无法序列化正式分镜。", exception);
        }
    }

    private String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
    private BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID, message);
    }

    private enum AssetKind {
        CHARACTER("characters", "c_", "CHARACTER", "character_asset"),
        SCENE("scenes", "s_", "SCENE", "scene_asset"),
        PROP("props", "p_", "PROP", "prop_asset");

        private final String jsonField;
        private final String prefix;
        private final String assetType;
        private final String table;

        AssetKind(String jsonField, String prefix, String assetType, String table) {
            this.jsonField = jsonField;
            this.prefix = prefix;
            this.assetType = assetType;
            this.table = table;
        }
    }

    private record Episode(int episodeNo, String fingerprint) {}
    private record IndexedSegment(int ordinal, EpisodeSourceSegment segment) {}
    private record Material(
        AssetKind kind, String key, Long assetId, Long variantId, String name, String variantName,
        String role, String sourceName, String resolutionStatus, String sourceType,
        boolean lockedByUser, int sortOrder, Long createdBy
    ) {
        static Material unmatched(AssetKind kind, String name) {
            return new Material(kind, null, null, null, name, null,
                kind == AssetKind.SCENE ? "MAIN" : "VISIBLE", name, "UNRESOLVED",
                "AI", false, 0, null);
        }

        Material withSortOrder(int order) {
            return new Material(kind, key, assetId, variantId, name, variantName, role, sourceName,
                resolutionStatus, sourceType, lockedByUser, order, createdBy);
        }
    }
    private record MaterialSet(List<Material> materials) {
        boolean pending() {
            return materials.stream().anyMatch(material -> !"RESOLVED".equals(material.resolutionStatus));
        }

        int unresolvedCount() {
            return (int) materials.stream()
                .filter(material -> "UNRESOLVED".equals(material.resolutionStatus)).count();
        }

        int assetPendingCount() {
            return (int) materials.stream()
                .filter(material -> "ASSET_PENDING".equals(material.resolutionStatus)).count();
        }
    }
    private record RenderedPrompt(String plainText, ObjectNode document) {}

    private static final class LockedMaterialSnapshot {
        private final Map<String, List<Material>> byRange;
        private final List<Long> storyboardIds;
        private final Set<String> matched = new HashSet<>();

        private LockedMaterialSnapshot(Map<String, List<Material>> byRange, List<Long> storyboardIds) {
            Map<String, List<Material>> copy = new LinkedHashMap<>();
            byRange.forEach((key, value) -> copy.put(key, List.copyOf(value)));
            this.byRange = Map.copyOf(copy);
            this.storyboardIds = List.copyOf(storyboardIds);
        }

        List<Material> consume(String range) {
            List<Material> values = byRange.getOrDefault(range, List.of());
            if (!values.isEmpty()) matched.add(range);
            return values;
        }

        List<Long> storyboardIds() {
            return storyboardIds;
        }

        List<String> unmatchedRanges() {
            return byRange.keySet().stream().filter(range -> !matched.contains(range)).sorted().toList();
        }
    }

    private record ValidatedStoryboard(
        int storyboardNo,
        BigDecimal total,
        JsonNode plan,
        RenderedPrompt prompt,
        String materialStatus,
        MaterialSet materials
    ) {}
}

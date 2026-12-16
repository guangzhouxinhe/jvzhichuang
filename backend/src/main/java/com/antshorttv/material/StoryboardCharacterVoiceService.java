package com.antshorttv.material;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoryboardCharacterVoiceService {
    private final JdbcTemplate jdbc;
    private final ProjectPermissionGuard permissions;
    private final ProjectAudioService audio;

    public StoryboardCharacterVoiceService(JdbcTemplate jdbc, ProjectPermissionGuard permissions, ProjectAudioService audio) {
        this.jdbc = jdbc; this.permissions = permissions; this.audio = audio;
    }

    public EffectiveVoice current(Long tenant, Long project, Long storyboard, Long character, Long variant) {
        requireBinding(tenant, project, storyboard, character, variant, "STORYBOARD:VIEW");
        var choices = choicesForVideo(tenant, project, storyboard).stream()
            .filter(choice -> choice.characterId().equals(character) && java.util.Objects.equals(choice.variantId(), variant)).toList();
        if (choices.isEmpty()) return new EffectiveVoice(null, false);
        var choice = choices.get(0);
        return new EffectiveVoice(audio.reference(tenant, choice.sourceProjectId(), choice.resourceType(), choice.resourceId()), choice.overridden());
    }

    @Transactional
    public EffectiveVoice bind(Long tenant, Long project, Long storyboard, Long character, Long variant,
        Long sourceProject, String type, Long resourceId) {
        var user = permissions.require(tenant, project, "STORYBOARD:EDIT");
        requireBinding(tenant, project, storyboard, character, variant, "STORYBOARD:EDIT");
        var reference = audio.reference(tenant, sourceProject, type, resourceId);
        com.antshorttv.video.ReferenceAudioPlan.requireSource(reference.durationSeconds(), reference.name());
        jdbc.update("""
            insert into storyboard_character_voice
              (tenant_id,project_id,storyboard_id,character_id,variant_id,source_project_id,resource_type,resource_id,updated_by,created_at,updated_at)
            values (?,?,?,?,?,?,?,?,?,current_timestamp,current_timestamp)
            on duplicate key update source_project_id=values(source_project_id),resource_type=values(resource_type),
              resource_id=values(resource_id),updated_by=values(updated_by),updated_at=current_timestamp
            """, tenant, project, storyboard, character, variant == null ? 0L : variant, sourceProject, type, resourceId, user.userId());
        return new EffectiveVoice(reference, true);
    }

    @Transactional
    public EffectiveVoice reset(Long tenant, Long project, Long storyboard, Long character, Long variant) {
        requireBinding(tenant, project, storyboard, character, variant, "STORYBOARD:EDIT");
        jdbc.update("delete from storyboard_character_voice where tenant_id=? and project_id=? and storyboard_id=? and character_id=? and variant_id=?",
            tenant, project, storyboard, character, variant == null ? 0L : variant);
        return current(tenant, project, storyboard, character, variant);
    }

    private void requireBinding(Long tenant, Long project, Long storyboard, Long character, Long variant, String permission) {
        permissions.require(tenant, project, permission);
        var rows = jdbc.queryForList("""
            select r.id from storyboard_asset_reference r
              join storyboard s on s.id=r.storyboard_id and s.tenant_id=r.tenant_id and s.project_id=r.project_id and s.deleted_at is null
              join character_asset c on c.id=r.asset_id and c.tenant_id=r.tenant_id and c.project_id=r.project_id and c.deleted_at is null
             where r.tenant_id=? and r.project_id=? and r.storyboard_id=? and r.asset_type='CHARACTER'
               and r.asset_id=? and coalesce(r.variant_id,0)=? and r.retired_at is null
            """, Long.class, tenant, project, storyboard, character, variant == null ? 0L : variant);
        if (rows.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "当前分镜未绑定该角色形态，请刷新后重试。");
    }

    /** Called by video preparation only after authorizing the target storyboard; source audio is authorized separately. */
    public List<VoiceChoice> choicesForVideo(Long tenant, Long project, Long storyboard) {
        return jdbc.query("""
            select r.asset_id,c.name as character_name,r.variant_id,v.name as variant_name,r.reference_role,r.sort_order,
                   coalesce(o.source_project_id,d.source_project_id) as source_project_id,
                   coalesce(o.resource_type,d.resource_type) as resource_type,
                   coalesce(o.resource_id,d.resource_id) as resource_id,
                   case when o.id is null then false else true end as overridden
              from storyboard_asset_reference r
              join storyboard s on s.id=r.storyboard_id and s.tenant_id=r.tenant_id and s.project_id=r.project_id and s.deleted_at is null
              join character_asset c on c.id=r.asset_id and c.tenant_id=r.tenant_id and c.project_id=r.project_id and c.deleted_at is null
              left join asset_visual_variant v on v.id=r.variant_id and v.tenant_id=r.tenant_id and v.project_id=r.project_id and v.deleted_at is null
              left join storyboard_character_voice o on o.tenant_id=r.tenant_id and o.project_id=r.project_id
                and o.storyboard_id=r.storyboard_id and o.character_id=r.asset_id and o.variant_id=coalesce(r.variant_id,0)
              left join character_voice_reference d on d.tenant_id=r.tenant_id and d.project_id=r.project_id and d.character_id=r.asset_id
             where r.tenant_id=? and r.project_id=? and r.storyboard_id=? and r.asset_type='CHARACTER'
               and r.retired_at is null and (o.id is not null or d.id is not null)
             order by r.sort_order,r.id
            """, (rs, index) -> new VoiceChoice(rs.getLong("asset_id"), rs.getString("character_name"),
                rs.getObject("variant_id", Long.class), rs.getString("variant_name"), rs.getString("reference_role"),
                rs.getInt("sort_order"), rs.getLong("source_project_id"), rs.getString("resource_type"), rs.getLong("resource_id"), rs.getBoolean("overridden")),
            tenant, project, storyboard);
    }

    public record EffectiveVoice(ProjectAudioService.AudioReference audio, boolean overridden) {}

    public static List<JsonNode> voiceNodesForVideo(JsonNode document) {
        if (document == null || document.path("version").asInt() != 3) return List.of();
        var speakers = new HashSet<Long>();
        var nodes = document.path("nodes");
        for (var node : nodes) {
            if ("dialogue".equals(node.path("type").asText()) && node.hasNonNull("speakerId")
                && !node.path("text").asText("").isBlank()) {
                speakers.add(node.path("speakerId").asLong());
            }
        }
        var voiceNodes = new ArrayList<JsonNode>();
        for (var node : nodes) {
            String type = node.path("type").asText();
            if (("voice".equals(type) || "dialogue".equals(type)) && speakers.contains(node.path("speakerId").asLong())) {
                voiceNodes.add(node);
            }
        }
        return voiceNodes;
    }

    public List<VoiceChoice> choicesForVideo(Long tenant, Long project, Long storyboard,
        JsonNode document) {
        var voiceNodes = voiceNodesForVideo(document);
        if (voiceNodes.isEmpty()) return List.of();
        var choices = new ArrayList<>(choicesForVideo(tenant, project, storyboard));
        choices.removeIf(choice -> voiceNodes.stream()
            .noneMatch(node -> choice.characterId().equals(node.path("speakerId").asLong())));
        var selections = new java.util.LinkedHashMap<Long, JsonNode>();
        for (var node : voiceNodes) {
            long character = node.path("speakerId").asLong();
            var names = jdbc.queryForList("select name from character_asset where tenant_id=? and project_id=? and id=? and deleted_at is null",
                String.class, tenant, project, character);
            if (names.isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "台词角色不存在或不属于当前项目。");
            String mode = node.path("voiceMode").asText("INHERIT");
            if ("INHERIT".equals(mode)) {
                if (!selections.containsKey(character) && choices.stream().noneMatch(choice -> choice.characterId().equals(character))) {
                    choices.addAll(jdbc.query("""
                        select source_project_id,resource_type,resource_id from character_voice_reference
                         where tenant_id=? and project_id=? and character_id=?
                        """, (rs, index) -> new VoiceChoice(character, names.get(0), null, null, "VOICE", choices.size(),
                            rs.getLong("source_project_id"), rs.getString("resource_type"), rs.getLong("resource_id"), false),
                        tenant, project, character));
                }
                continue;
            }
            var previous = selections.putIfAbsent(character, node);
            if (previous != null) {
                var previousVoice = previous.path("voice");
                var selectedVoice = node.path("voice");
                if (!previous.path("voiceMode").equals(node.path("voiceMode"))
                    || !previousVoice.path("sourceProjectId").asText().equals(selectedVoice.path("sourceProjectId").asText())
                    || !previousVoice.path("resourceType").asText().equals(selectedVoice.path("resourceType").asText())
                    || !previousVoice.path("resourceId").asText().equals(selectedVoice.path("resourceId").asText())) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "同一角色的台词音色设置冲突，请统一后生成。");
                }
                continue;
            }
            choices.removeIf(choice -> choice.characterId().equals(character));
            if ("NONE".equals(mode)) continue;
            var voice = node.path("voice");
            if (!"EXPLICIT".equals(mode) || !voice.path("sourceProjectId").isIntegralNumber()
                || voice.path("sourceProjectId").asLong() <= 0 || !voice.path("resourceId").isIntegralNumber()
                || voice.path("resourceId").asLong() <= 0
                || !java.util.Set.of("PROJECT_AUDIO_ASSET", "AI_VOICE_RESULT", "SYSTEM_AUDIO_ASSET").contains(voice.path("resourceType").asText())) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "台词音色引用不正确。");
            }
            choices.add(new VoiceChoice(character, names.get(0), null, null, "VOICE", choices.size(),
                voice.path("sourceProjectId").asLong(), voice.path("resourceType").asText(), voice.path("resourceId").asLong(), true));
        }
        return List.copyOf(choices);
    }
    public record VoiceChoice(Long characterId, String characterName, Long variantId, String variantName,
        String referenceRole, int sortOrder, Long sourceProjectId, String resourceType, Long resourceId, boolean overridden) {}
}

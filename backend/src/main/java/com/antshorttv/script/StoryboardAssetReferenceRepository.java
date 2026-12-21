package com.antshorttv.script;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class StoryboardAssetReferenceRepository {
    private static final String ORDER_BY = """
         order by case asset_type when 'CHARACTER' then 0 when 'SCENE' then 1 else 2 end,
                  sort_order, id
        """;

    private final JdbcTemplate jdbc;
    private final StoryboardAssetReferenceMapper mapper;

    public StoryboardAssetReferenceRepository(
        JdbcTemplate jdbc,
        StoryboardAssetReferenceMapper mapper
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public List<StoryboardAssetReferenceEntity> listActive(
        Long tenantId, Long projectId, Long storyboardId
    ) {
        return jdbc.query("""
            select * from storyboard_asset_reference
             where tenant_id = ? and project_id = ? and storyboard_id = ? and retired_at is null
            """ + ORDER_BY, this::map, tenantId, projectId, storyboardId);
    }

    public Map<Long, List<StoryboardAssetReferenceEntity>> listActiveForStoryboards(
        Long tenantId, Long projectId, List<Long> storyboardIds
    ) {
        if (storyboardIds == null || storyboardIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", Collections.nCopies(storyboardIds.size(), "?"));
        List<Object> arguments = new ArrayList<>(List.of(tenantId, projectId));
        arguments.addAll(storyboardIds);
        List<StoryboardAssetReferenceEntity> rows = jdbc.query("""
            select * from storyboard_asset_reference
             where tenant_id = ? and project_id = ? and retired_at is null
               and storyboard_id in (%s)
            """.formatted(placeholders) + ORDER_BY, this::map, arguments.toArray());
        Map<Long, List<StoryboardAssetReferenceEntity>> grouped = new LinkedHashMap<>();
        rows.forEach(row -> grouped.computeIfAbsent(row.storyboardId, ignored -> new ArrayList<>()).add(row));
        return grouped;
    }

    private <T> List<T> queryWithFallback(
        Long tenantId, Long projectId, List<Long> storyboardIds, org.springframework.jdbc.core.RowMapper<T> rowMapper
    ) {
        if (storyboardIds == null || storyboardIds.isEmpty()) return List.of();
        String placeholders = String.join(",", Collections.nCopies(storyboardIds.size(), "?"));
        List<Object> arguments = new ArrayList<>(List.of(tenantId, projectId));
        arguments.addAll(storyboardIds);
        return jdbc.query("""
            select reference.*,
                   coalesce(character_row.name,scene_row.name,prop_row.name) asset_name,
                   variant_row.name variant_name,variant_row.current_image_url,
                   replacement.id fallback_id,replacement.name fallback_name,
                   replacement.current_image_url fallback_url,replacement.generation_status fallback_status,
                   replacement.current_image_result_id fallback_result
              from storyboard_asset_reference reference
              left join character_asset character_row on reference.asset_type='CHARACTER'
                and character_row.id=reference.asset_id and character_row.tenant_id=reference.tenant_id
                and character_row.project_id=reference.project_id and character_row.deleted_at is null
              left join scene_asset scene_row on reference.asset_type='SCENE'
                and scene_row.id=reference.asset_id and scene_row.tenant_id=reference.tenant_id
                and scene_row.project_id=reference.project_id and scene_row.deleted_at is null
              left join prop_asset prop_row on reference.asset_type='PROP'
                and prop_row.id=reference.asset_id and prop_row.tenant_id=reference.tenant_id
                and prop_row.project_id=reference.project_id and prop_row.deleted_at is null
              left join asset_visual_variant variant_row on variant_row.id=reference.variant_id
                and variant_row.tenant_id=reference.tenant_id and variant_row.project_id=reference.project_id
                and variant_row.deleted_at is null
              left join asset_visual_variant deleted_variant on deleted_variant.id=reference.variant_id
                and deleted_variant.tenant_id=reference.tenant_id and deleted_variant.project_id=reference.project_id
                and deleted_variant.asset_type=reference.asset_type and deleted_variant.asset_id=reference.asset_id
                and deleted_variant.deleted_at is not null and reference.asset_type in ('SCENE','PROP')
              left join asset_visual_variant replacement on replacement.tenant_id=deleted_variant.tenant_id
                and replacement.project_id=deleted_variant.project_id and replacement.asset_type=deleted_variant.asset_type
                and replacement.asset_id=deleted_variant.asset_id and replacement.is_primary=true and replacement.deleted_at is null
             where reference.tenant_id=? and reference.project_id=? and reference.retired_at is null
               and reference.storyboard_id in (%s)
             order by case reference.asset_type
                        when 'CHARACTER' then 0 when 'SCENE' then 1 else 2 end,
                      reference.sort_order, reference.id
            """.formatted(placeholders), rowMapper, arguments.toArray());
    }

    public List<StoryboardAssetReferenceEntity> listForVideo(
        Long tenantId, Long projectId, Long storyboardId, Map<Long, Long> variantRemap
    ) {
        var production = new PropProductionService(jdbc, new com.fasterxml.jackson.databind.ObjectMapper());
        return queryWithFallback(tenantId, projectId, List.of(storyboardId), (rs, index) -> {
            var row = map(rs, index);
            if (canFallback(rs, production, tenantId, projectId)) {
                long replacement = rs.getLong("fallback_id");
                variantRemap.put(row.variantId, replacement);
                row.variantId = replacement;
                row.resolutionStatus = fallbackStatus(rs);
            }
            return row;
        });
    }

    private boolean canFallback(ResultSet rs, PropProductionService production, Long tenantId, Long projectId)
        throws SQLException {
        return rs.getObject("fallback_id") != null && rs.getString("asset_name") != null
            && (!"PROP".equals(rs.getString("asset_type"))
                || production.policy(tenantId, projectId, rs.getLong("asset_id")).isEmpty());
    }

    public Map<Long, List<StoryboardAssetReferenceResponse>> listResponsesForStoryboards(
        Long tenantId, Long projectId, List<Long> storyboardIds
    ) {
        var production = new PropProductionService(jdbc, new com.fasterxml.jackson.databind.ObjectMapper());
        var rows = queryWithFallback(tenantId, projectId, storyboardIds,
            (rs, rowNum) -> {
                var reference = new StoryboardAssetReferenceResponse(
                    rs.getLong("id"), rs.getString("asset_type"),
                    rs.getObject("asset_id", Long.class), rs.getString("asset_name"),
                    rs.getObject("variant_id", Long.class), rs.getString("variant_name"),
                    rs.getString("current_image_url"), rs.getString("reference_role"),
                    rs.getInt("sort_order"), rs.getString("resolution_status"),
                    rs.getString("source_type"), rs.getString("source_name"),
                    rs.getBoolean("locked_by_user"));
                if (canFallback(rs, production, tenantId, projectId)) {
                    reference = withFallback(reference, rs);
                }
                return Map.entry(rs.getLong("storyboard_id"), reference);
            });
        Map<Long, List<StoryboardAssetReferenceResponse>> grouped = new LinkedHashMap<>();
        rows.forEach(row -> grouped.computeIfAbsent(row.getKey(), ignored -> new ArrayList<>())
            .add(production.reference(tenantId, projectId, row.getValue())));
        return grouped;
    }

    private String fallbackStatus(ResultSet rs) throws SQLException {
        String url = rs.getString("fallback_url");
        boolean usable = "COMPLETED".equals(rs.getString("fallback_status"))
            && (rs.getObject("fallback_result") != null || (url != null && !url.isBlank()));
        return usable ? "RESOLVED" : "ASSET_PENDING";
    }

    private StoryboardAssetReferenceResponse withFallback(StoryboardAssetReferenceResponse reference,
        ResultSet rs) throws SQLException {
        return new StoryboardAssetReferenceResponse(reference.id(), reference.assetType(), reference.assetId(),
            reference.assetName(), rs.getLong("fallback_id"), rs.getString("fallback_name"), rs.getString("fallback_url"), reference.referenceRole(),
            reference.sortOrder(), fallbackStatus(rs), reference.sourceType(),
            reference.sourceName(), reference.lockedByUser());
    }

    @Transactional
    public void replace(
        Long tenantId,
        Long projectId,
        Long storyboardId,
        List<StoryboardAssetReferenceEntity> replacements,
        LocalDateTime now
    ) {
        jdbc.update("""
            update storyboard_asset_reference
               set retired_at = ?, updated_at = ?
             where tenant_id = ? and project_id = ? and storyboard_id = ? and retired_at is null
            """, now, now, tenantId, projectId, storyboardId);
        insertNew(tenantId, projectId, storyboardId, replacements, now);
    }

    /** For freshly inserted storyboard IDs; no existing reference range needs retirement. */
    @Transactional
    public void insertNew(
        Long tenantId,
        Long projectId,
        Long storyboardId,
        List<StoryboardAssetReferenceEntity> replacements,
        LocalDateTime now
    ) {
        if (replacements == null) return;
        for (StoryboardAssetReferenceEntity entity : replacements) {
            entity.id = null;
            entity.tenantId = tenantId;
            entity.projectId = projectId;
            entity.storyboardId = storyboardId;
            entity.createdAt = now;
            entity.updatedAt = now;
            entity.retiredAt = null;
            mapper.insert(entity);
        }
    }

    public void copyActiveToNewStoryboard(
        Long tenantId, Long projectId, Long sourceStoryboardId, Long targetStoryboardId, Long userId
    ) {
        jdbc.update("""
            insert into storyboard_asset_reference
                (tenant_id, project_id, storyboard_id, asset_type, asset_id, variant_id,
                 reference_role, sort_order, resolution_status, source_type, source_name,
                 locked_by_user, created_by, created_at, updated_at)
            select tenant_id, project_id, ?, asset_type, asset_id, variant_id,
                   reference_role, sort_order, resolution_status, source_type, source_name,
                   locked_by_user, ?, now(), now()
              from storyboard_asset_reference
             where tenant_id = ? and project_id = ? and storyboard_id = ? and retired_at is null
            """, targetStoryboardId, userId, tenantId, projectId, sourceStoryboardId);
    }

    public void retireForStoryboards(
        Long tenantId, Long projectId, List<Long> storyboardIds, LocalDateTime now
    ) {
        if (storyboardIds == null || storyboardIds.isEmpty()) return;
        String placeholders = String.join(",", Collections.nCopies(storyboardIds.size(), "?"));
        List<Object> arguments = new ArrayList<>(List.of(now, now, tenantId, projectId));
        arguments.addAll(storyboardIds);
        jdbc.update("""
            update storyboard_asset_reference set retired_at=?,updated_at=?
             where tenant_id=? and project_id=? and retired_at is null
               and storyboard_id in (%s)
            """.formatted(placeholders), arguments.toArray());
    }

    private StoryboardAssetReferenceEntity map(ResultSet rs, int rowNumber) throws SQLException {
        StoryboardAssetReferenceEntity entity = new StoryboardAssetReferenceEntity();
        entity.id = rs.getLong("id");
        entity.tenantId = rs.getLong("tenant_id");
        entity.projectId = rs.getLong("project_id");
        entity.storyboardId = rs.getLong("storyboard_id");
        entity.assetType = rs.getString("asset_type");
        entity.assetId = rs.getObject("asset_id", Long.class);
        entity.variantId = rs.getObject("variant_id", Long.class);
        entity.referenceRole = rs.getString("reference_role");
        entity.sortOrder = rs.getInt("sort_order");
        entity.resolutionStatus = rs.getString("resolution_status");
        entity.sourceType = rs.getString("source_type");
        entity.sourceName = rs.getString("source_name");
        entity.lockedByUser = rs.getBoolean("locked_by_user");
        entity.generatedByRunId = rs.getObject("generated_by_run_id", Long.class);
        entity.createdBy = rs.getLong("created_by");
        entity.createdAt = rs.getTimestamp("created_at").toLocalDateTime();
        entity.updatedAt = rs.getTimestamp("updated_at").toLocalDateTime();
        var retiredAt = rs.getTimestamp("retired_at");
        entity.retiredAt = retiredAt == null ? null : retiredAt.toLocalDateTime();
        return entity;
    }
}

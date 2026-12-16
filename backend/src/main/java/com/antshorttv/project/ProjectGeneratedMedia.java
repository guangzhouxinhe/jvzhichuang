package com.antshorttv.project;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;

/** Discovers verified generated keys; discovery alone does not authorize deletion. */
final class ProjectGeneratedMedia {
    private final JdbcTemplate jdbc;

    ProjectGeneratedMedia(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<String> candidates(long tenantId, long projectId, String pinnedProfile) {
        return media(tenantId, projectId, pinnedProfile).stream().map(ResultObject::key).distinct().toList();
    }

    List<ResultObject> media(long tenantId, long projectId, String pinnedProfile) {
        if (tenantId <= 0 || projectId <= 0 || pinnedProfile == null || pinnedProfile.isBlank()) {
            throw new IllegalArgumentException("Missing project or storage scope");
        }
        if (!hasPinnedProfile(pinnedProfile)) return List.of();
        String scope = "materials/" + tenantId + "/" + projectId + "/";
        var keys = new LinkedHashSet<ResultObject>();
        var uncertainImages = new HashSet<String>();
        jdbc.query("""
            select r.id, r.task_id, r.storage_path, m.object_key, m.rendition_type
              from ai_image_result r
              join ai_image_task t on t.id=r.task_id and t.tenant_id=r.tenant_id and t.project_id=r.project_id
              join media_object o on o.tenant_id=r.tenant_id and o.project_id=r.project_id
                and o.asset_type='AI_IMAGE_RESULT' and o.asset_id=r.id and o.rendition_type='ORIGINAL'
                and o.object_key=r.storage_path and o.storage_profile=?
              join media_object m on m.tenant_id=o.tenant_id and m.project_id=o.project_id
                and m.asset_type=o.asset_type and m.asset_id=o.asset_id and m.version_id=o.version_id
                and m.storage_profile=o.storage_profile
             where r.tenant_id=? and r.project_id=? and t.status='SUCCESS'
               and o.status='READY'
               and not exists (select 1 from video_frame_capture f where f.image_result_id=r.id)
               and not exists (select 1 from media_object u where u.tenant_id=o.tenant_id
                 and u.project_id=o.project_id and u.asset_type=o.asset_type and u.asset_id=o.asset_id
                 and (u.version_id<>o.version_id or u.storage_profile is null or u.storage_profile<>o.storage_profile
                   or u.status<>'READY' or u.rendition_type not in ('ORIGINAL','DISPLAY_IMAGE_SLIM','LIST_THUMBNAIL')))
               and not exists (select 1 from media_processing_job j
                 where j.tenant_id=r.tenant_id and j.project_id=r.project_id and j.input_key=o.object_key
                   and (j.status <> 'SUCCEEDED' or not exists (select 1 from media_object d
                     where d.id=j.media_object_id and d.version_id=o.version_id and d.object_key=j.output_key
                       and d.tenant_id=o.tenant_id and d.project_id=o.project_id and d.asset_type=o.asset_type
                       and d.asset_id=o.asset_id and d.storage_profile=o.storage_profile and d.status='READY')))
            """, row -> {
                String original = row.getString("storage_path");
                String key = row.getString("object_key");
                String pattern = Pattern.quote(scope + "images/") + "[0-9]{6}/" + row.getLong("id")
                    + "/task-" + row.getLong("task_id") + "-[0-9]+/original\\.(png|jpe?g|webp|gif)";
                if (!original.matches(pattern)) return;
                String parent = original.substring(0, original.lastIndexOf('/') + 1);
                boolean verified = switch (row.getString("rendition_type")) {
                    case "ORIGINAL" -> original.equals(key);
                    case "DISPLAY_IMAGE_SLIM" -> key.matches(Pattern.quote(parent) + "derived/display\\.(png|jpe?g|webp|gif)");
                    case "LIST_THUMBNAIL" -> key.equals(parent + "derived/thumbnail-480-v1.webp");
                    default -> false;
                };
                if (verified) keys.add(new ResultObject(key, original, "ai-image-results", row.getLong("id")));
                else uncertainImages.add(original);
            }, pinnedProfile, tenantId, projectId);
        jdbc.query("""
            select r.id, r.task_id, r.storage_path from ai_video_result r
              join ai_video_task t on t.id=r.task_id and t.tenant_id=r.tenant_id and t.project_id=r.project_id
             where r.tenant_id=? and r.project_id=? and t.status='SUCCEEDED'
               and r.processing_type is null and r.source_result_id is null
               and not exists (select 1 from ai_video_result p where p.tenant_id=r.tenant_id
                 and p.project_id=r.project_id and p.storage_path=r.storage_path
                 and (p.processing_type is not null or p.source_result_id is not null))
            """, row -> {
                String key = row.getString("storage_path");
                if (key != null && key.matches(Pattern.quote(scope + "videos/") + "[0-9]{6}/" + row.getLong("task_id")
                    + "/result/original\\.mp4")) keys.add(new ResultObject(key, key, "ai-video-results", row.getLong("id")));
            }, tenantId, projectId);
        return keys.stream().filter(entry -> !uncertainImages.contains(entry.original())).toList();
    }

    boolean hasPinnedProfile(String profile) {
        return jdbc.queryForList("select profile from object_storage_location_pin where id=1", String.class)
            .equals(List.of(profile));
    }

    // Historical rows can share a storage key even when only one is eligible by task provenance.
    List<ResultObject> withVideoAliases(long tenant, long project, List<ResultObject> media) {
        var videoKeys = new HashSet<String>();
        for (var entry : media) if ("ai-video-results".equals(entry.route())) videoKeys.add(entry.key());
        if (videoKeys.isEmpty()) return media;
        var expanded = new LinkedHashSet<>(media);
        jdbc.query("select id, storage_path from ai_video_result where tenant_id=? and project_id=?", row -> {
            String key = row.getString("storage_path");
            if (videoKeys.contains(key)) expanded.add(new ResultObject(key, key, "ai-video-results", row.getLong("id")));
        }, tenant, project);
        return List.copyOf(expanded);
    }

    record ResultObject(String key, String original, String route, long id) {}
}

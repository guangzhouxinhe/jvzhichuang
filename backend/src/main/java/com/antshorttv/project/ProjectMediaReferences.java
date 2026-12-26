package com.antshorttv.project;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

final class ProjectMediaReferences {
    private final JdbcTemplate jdbc;

    ProjectMediaReferences(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Set<String> retainedFamilies(long tenant, long project, List<ProjectGeneratedMedia.ResultObject> media) {
        if (media.isEmpty()) return Set.of();
        var byKey = new HashMap<String, Set<String>>();
        var byRoute = new HashMap<String, Set<String>>();
        for (var object : media) {
            add(byKey, object.key(), object.original());
            add(byRoute, "api/projects/" + project + "/" + object.route() + "/" + object.id(), object.original());
        }
        var retained = new HashSet<String>();
        var scan = new Scan(tenant, project, byKey, byRoute, retained);
        scan.paths("library_drama", "deleted_at is null", "cover_url");
        scan.paths("library_episode", "deleted_at is null", "storage_path", "poster_url");
        scan.paths("miniapp_drama_release", "published=true", "cover_url");
        scan.paths("miniapp_release_episode e join miniapp_drama_release r on r.id=e.release_id", "r.published=true",
            "e.storage_path", "e.poster_url");
        scan.paths("project", "deleted_at is null and id<>" + project, "cover_url");
        scan.paths("free_creation_media", "1=1", "object_key", "thumbnail_key");
        scan.paths("product_catalog_view", "1=1", "object_key");
        scan.paths("video_decomposition_episode", "recreation=true", "storage_path");
        scan.paths("ai_video_result r join viral_recreation_shot s on s.storyboard_id=r.storyboard_id and s.tenant_id=r.tenant_id and s.project_id=r.project_id",
            "r.status='ACTIVE'", "r.storage_path");
        scan.paths("episode_video_version", "status='ACTIVE'", "storage_path", "video_url", "cover_url");
        scan.paths("shot_compose_result", "status='ACTIVE'", "storage_path", "video_url", "cover_url");
        scan.paths("episode_compose_item", "status='READY'", "video_url");
        String other = "(tenant_id<>" + tenant + " or project_id<>" + project + ")";
        scan.paths("media_object", "(" + other + " or project_id is null)", "object_key");
        scan.paths("material", "deleted_at is null and (" + other + " or coalesce(source_type,'')<>'AI_GENERATED')", "storage_path", "url", "cover_url");
        scan.paths("ai_image_result", other, "storage_path", "display_path", "thumbnail_path", "image_url", "thumbnail_url");
        scan.paths("ai_video_result", other, "storage_path", "video_url", "cover_url");
        String imageTask = other + " or status in ('PENDING','RUNNING','SETTLING','RENDERING')";
        String videoTask = other + " or status in ('PENDING','SUBMITTING','GENERATING')";
        scan.paths("ai_image_task", imageTask, "reference_images");
        scan.paths("ai_video_task", videoTask, "first_frame_url", "last_frame_url", "reference_images");
        scan.paths("ai_video_task_reference a join ai_video_task t on t.id=a.task_id",
            "a.tenant_id<>" + tenant + " or a.project_id<>" + project + " or t.status in ('PENDING','SUBMITTING','GENERATING')",
            "a.object_storage_path", "a.provider_url");
        scan.paths("virtual_avatar_task", other + " or status in ('QUEUED','RUNNING')", "source_storage_path", "source_image_url");
        scan.paths("ark_managed_resource", "resource_type='ASSET'", "source_storage_path", "source_url");
        scan.paths("video_tail_clip", "1=1", "source_key", "object_key");
        scan.paths("storyboard", other + " and deleted_at is null", "first_frame_url", "first_frame_image_url", "current_video_url", "current_shot_video_url");
        scan.paths("asset_visual_variant", other + " and deleted_at is null", "current_image_url");
        scan.resultIds("asset_visual_variant", other + " and deleted_at is null", "current_image_result_id", "ai-image-results");
        scan.resultIds("storyboard", other + " and deleted_at is null", "first_frame_result_id", "ai-image-results");
        scan.resultIds("storyboard", other + " and deleted_at is null", "first_frame_image_id", "ai-image-results");
        scan.resultIds("ai_video_task", videoTask, "first_frame_image_id", "ai-image-results");
        scan.resultIds("ai_video_task", videoTask, "last_frame_image_id", "ai-image-results");
        scan.resultIds("virtual_avatar_task", other + " or status in ('QUEUED','RUNNING')", "source_image_result_id", "ai-image-results");
        scan.resultIds("storyboard", other + " and deleted_at is null", "current_video_result_id", "ai-video-results");
        scan.resultIds("video_frame_capture", "1=1", "source_video_result_id", "ai-video-results");
        scan.resultIds("video_tail_clip", "1=1", "source_result_id", "ai-video-results");
        scan.resultIds("video_tail_preparation", "status in ('PENDING','PROBING')", "source_result_id", "ai-video-results");
        scan.resultIds("continuation_tail_reservation", "expires_at>current_timestamp", "source_result_id", "ai-video-results");
        scan.resultIds("subtitle_erase_task", "1=1", "source_result_id", "ai-video-results");
        scan.resultIds("ai_video_result", "source_result_id is not null", "source_result_id", "ai-video-results");
        scan.resultIds("video_continuation_settings", other + " and enabled=true", "source_result_id", "ai-video-results");
        String continuation = "video_continuation_step s join video_continuation_run r on r.id=s.run_id";
        String pending = "r.active_slot=1 and s.status not in ('REUSED','SUCCEEDED','CANCELED')";
        scan.resultIds(continuation, pending, "s.source_result_id", "ai-video-results");
        scan.resultIds(continuation, "r.active_slot=1", "s.result_id", "ai-video-results");
        jdbc.query("select prepared_snapshot_json from seedance_avatar_recovery where status in ('PENDING','RUNNING')", row -> {
            ContinuationMediaReferences.read(row.getString(1)).paths().forEach(scan::path);
        });
        jdbc.query("select s.snapshot_json from " + continuation + " where " + pending, row -> {
            var snapshot = ContinuationMediaReferences.read(row.getString(1));
            snapshot.paths().forEach(scan::path);
            for (Long id : snapshot.imageResultIds()) {
                scan.mark(byRoute.get("api/projects/" + project + "/ai-image-results/" + id));
            }
        });
        for (String asset : List.of("character_asset", "scene_asset", "prop_asset")) {
            scan.paths(asset, other + " and deleted_at is null", "main_image_url");
            scan.resultIds(asset, other + " and deleted_at is null", "main_image_result_id", "ai-image-results");
        }
        // Ordinary downloads and editable draft snapshots store project/result IDs, not COS paths.
        // Keep the batch if an active request names this project; include nested clip sources.
        if (!jdbc.queryForList("""
            select id from download_task where tenant_id=? and status in ('QUEUED','RUNNING')
              and request_json regexp ? limit 1
            """, String.class, tenant, "\"projectId\"[[:space:]]*:[[:space:]]*" + project + "[[:space:]]*[,}]").isEmpty()) {
            media.forEach(entry -> retained.add(entry.original()));
        }
        return retained;
    }

    private static void add(Map<String, Set<String>> map, String reference, String family) {
        map.computeIfAbsent(reference, ignored -> new HashSet<>()).add(family);
    }

    private final class Scan {
        private final long project;
        private final String keyPrefix;
        private final String routePrefix;
        private final Map<String, Set<String>> keys;
        private final Map<String, Set<String>> routes;
        private final Set<String> retained;

        private Scan(long tenant, long project, Map<String, Set<String>> keys, Map<String, Set<String>> routes,
            Set<String> retained) {
            this.project = project;
            keyPrefix = "%materials/" + tenant + "/" + project + "/%";
            routePrefix = "%api/projects/" + project + "/ai-%-results/%";
            this.keys = keys;
            this.routes = routes;
            this.retained = retained;
        }

        private void paths(String table, String where, String... columns) {
            for (String column : columns) {
                // Also inspect percent-encoded values, for which a literal prefix search is insufficient.
                jdbc.query("select " + column + " from " + table + " where (" + where + ") and ("
                    + column + " like ? or " + column + " like ? or " + column + " like ? escape '!')",
                    row -> {
                        for (String value : row.getString(1).split("\\R")) {
                            path(value);
                        }
                    }, keyPrefix, routePrefix, "%!%%");
            }
        }

        private void path(String value) {
            String path = ProjectMediaReferenceGuard.mediaPath(value);
            mark(keys.get(path));
            int resultSegment = path.indexOf("-results/");
            if (resultSegment >= 0 && path.startsWith("api/projects/" + project + "/")) {
                int suffix = path.indexOf('/', resultSegment + "-results/".length());
                mark(routes.get(suffix < 0 ? path : path.substring(0, suffix)));
            }
        }

        private void resultIds(String table, String where, String column, String route) {
            String prefix = "api/projects/" + project + "/" + route + "/";
            var ids = routes.keySet().stream().filter(value -> value.startsWith(prefix))
                .map(value -> Long.valueOf(value.substring(prefix.length()))).toList();
            for (int start = 0; start < ids.size(); start += 200) {
                var batch = ids.subList(start, Math.min(start + 200, ids.size()));
                String placeholders = String.join(",", java.util.Collections.nCopies(batch.size(), "?"));
                jdbc.query("select distinct " + column + " from " + table + " where (" + where + ") and "
                    + column + " in (" + placeholders + ")", row -> { mark(routes.get(prefix + row.getLong(1))); }, batch.toArray());
            }
        }

        private void mark(Set<String> families) {
            if (families != null) retained.addAll(families);
        }
    }
}

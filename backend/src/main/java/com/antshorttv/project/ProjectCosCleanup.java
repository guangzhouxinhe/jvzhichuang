package com.antshorttv.project;

import com.antshorttv.storage.ObjectStorageService;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class ProjectCosCleanup {
    private static final Logger log = LoggerFactory.getLogger(ProjectCosCleanup.class);
    private final JdbcTemplate jdbc;
    private final ObjectStorageService storage;
    private final ProjectGeneratedMedia generated;
    private final ProjectMediaReferences references;
    private final TransactionTemplate transactions;
    private final boolean workerEnabled;

    ProjectCosCleanup(JdbcTemplate jdbc, ObjectStorageService storage, PlatformTransactionManager manager,
        @Value("${project.cos-cleanup.worker-enabled:false}") boolean workerEnabled) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.generated = new ProjectGeneratedMedia(jdbc);
        this.references = new ProjectMediaReferences(jdbc);
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.workerEnabled = workerEnabled;
        log.info("Project COS cleanup worker enabled={}", workerEnabled);
    }

    // Called under the archived project's lifecycle lock and committed with the soft delete.
    void enqueue(ProjectEntity project) {
        String profile = storage.storageProfileIdentity();
        var media = generated.media(project.tenantId, project.id, profile);
        if (media.isEmpty()) return;
        var retained = references.retainedFamilies(project.tenantId, project.id,
            generated.withVideoAliases(project.tenantId, project.id, media));
        retainUnverifiedRenditions(project, media, retained);
        var unique = new LinkedHashMap<String, ProjectGeneratedMedia.ResultObject>();
        for (var object : media) {
            if (!retained.contains(object.original())) unique.putIfAbsent(object.key(), object);
        }
        var ordered = unique.values().stream()
            .sorted(java.util.Comparator.comparing(object -> object.key().equals(object.original()))).toList();
        for (var object : ordered) {
            jdbc.update("""
                insert into project_cos_cleanup
                    (tenant_id, project_id, lifecycle_version, object_key, original_key, result_route, result_id,
                     storage_profile, next_attempt_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, project.tenantId, project.id, project.lifecycleVersion, object.key(), object.original(),
                object.route(), object.id(), profile, LocalDateTime.now());
        }
    }

    private void retainUnverifiedRenditions(ProjectEntity project, java.util.List<ProjectGeneratedMedia.ResultObject> media,
        java.util.Set<String> retained) {
        var verified = new HashMap<Long, HashSet<String>>();
        for (var object : media) {
            if ("ai-image-results".equals(object.route())) {
                verified.computeIfAbsent(object.id(), unused -> new HashSet<>()).add(object.key());
            }
        }
        if (verified.isEmpty()) return;
        jdbc.query("""
            select id, storage_path, display_path, thumbnail_path, image_url, thumbnail_url
            from ai_image_result where tenant_id=? and project_id=?
            """, row -> {
                var keys = verified.get(row.getLong("id"));
                if (keys == null) return;
                for (String column : java.util.List.of("display_path", "thumbnail_path")) {
                    String key = row.getString(column);
                    if (key != null && !key.isBlank() && !keys.contains(key)) retained.add(row.getString("storage_path"));
                }
                String route = "api/projects/" + project.id + "/ai-image-results/" + row.getLong("id") + "/";
                for (String column : java.util.List.of("image_url", "thumbnail_url")) {
                    String url = row.getString(column);
                    String path = ProjectMediaReferenceGuard.mediaPath(url);
                    if (url != null && !url.isBlank() && !keys.contains(path) && !path.startsWith(route)) {
                        retained.add(row.getString("storage_path"));
                    }
                }
            }, project.tenantId, project.id);
    }

    @Scheduled(fixedDelayString = "${project.cos-cleanup.fixed-delay-ms:30000}")
    void cleanDueObjects() {
        if (!workerEnabled) return;
        var projects = jdbc.queryForList("""
            select project_id from project_cos_cleanup where completed_at is null and next_attempt_at<=?
            group by project_id order by min(next_attempt_at), project_id limit 5
            """, Long.class, LocalDateTime.now());
        for (Long project : projects) {
            try {
                transactions.executeWithoutResult(status -> clean(project));
            } catch (RuntimeException failure) {
                log.warn("Project COS cleanup deferred: project={}, error={}", project, failure.getClass().getSimpleName());
                jdbc.update("""
                    update project_cos_cleanup set next_attempt_at=?
                    where project_id=? and completed_at is null and next_attempt_at<=?
                    """, LocalDateTime.now().plusMinutes(5), project, LocalDateTime.now());
            }
        }
    }

    private void clean(long project) {
        jdbc.queryForList("select id from project where id=? for update", Long.class, project);
        var rows = jdbc.query("""
            select c.id, c.tenant_id, c.lifecycle_version, c.object_key, c.storage_profile, c.original_key
            from project_cos_cleanup c
            where c.project_id=? and c.completed_at is null and c.next_attempt_at<=?
            order by c.next_attempt_at, c.id limit 20 for update
            """, (row, index) -> new PendingObject(row.getLong(1), row.getLong(2), row.getLong(3),
            row.getString(4), row.getString(5), row.getString(6)), project, LocalDateTime.now());
        if (rows.isEmpty()) return;
        var scope = rows.get(0);
        if (!scope.profile().equals(storage.storageProfileIdentity()) || !generated.hasPinnedProfile(scope.profile())) {
            throw new IllegalStateException("Project COS cleanup storage profile changed");
        }
        if (jdbc.queryForList("""
            select id from project where id=? and tenant_id=? and lifecycle_version=?
              and status='ARCHIVED' and deleted_at is not null
            """, Long.class, project, scope.tenant(), scope.version()).isEmpty()) {
            throw new IllegalStateException("Project COS cleanup lifecycle changed");
        }
        var dueFamilies = new HashSet<String>();
        rows.forEach(object -> dueFamilies.add(object.original()));
        var familyArgs = new java.util.ArrayList<Object>();
        familyArgs.add(project);
        familyArgs.addAll(dueFamilies);
        String placeholders = String.join(",", java.util.Collections.nCopies(dueFamilies.size(), "?"));
        var families = jdbc.query("""
            select object_key, original_key, result_route, result_id from project_cos_cleanup
             where project_id=? and original_key in (
            """ + placeholders + ")", (row, index) -> new ProjectGeneratedMedia.ResultObject(row.getString(1), row.getString(2),
                row.getString(3), row.getLong(4)), familyArgs.toArray());
        var retained = references.retainedFamilies(scope.tenant(), project, generated.withVideoAliases(scope.tenant(), project, families));
        for (String original : retained) {
            jdbc.update("""
                update project_cos_cleanup set retained_at=?, next_attempt_at=null
                 where project_id=? and original_key=? and completed_at is null
                """, LocalDateTime.now(), project, original);
        }
        for (var object : rows) {
            if (!retained.contains(object.original()) && object.tenant() == scope.tenant()
                && object.version() == scope.version() && object.profile().equals(scope.profile())) cleanObject(project, object);
        }
    }

    private void cleanObject(long project, PendingObject object) {
        // Keep the original until its queued renditions are confirmed gone, including after a partial failure.
        if (object.key().equals(object.original()) && !jdbc.queryForList("""
            select id from project_cos_cleanup where project_id=? and original_key=? and id<>?
             and completed_at is null limit 1
            """, Long.class, project, object.original(), object.id()).isEmpty()) {
            jdbc.update("update project_cos_cleanup set next_attempt_at=? where id=?", LocalDateTime.now().plusMinutes(1), object.id());
            return;
        }
        try {
            storage.delete(object.key());
        } catch (RuntimeException failure) {
            log.warn("Project COS object cleanup deferred: id={}, error={}", object.id(), failure.getClass().getSimpleName());
            jdbc.update("update project_cos_cleanup set next_attempt_at=? where id=?", LocalDateTime.now().plusMinutes(5), object.id());
            return;
        }
        jdbc.update("update project_cos_cleanup set completed_at=?, next_attempt_at=null where id=?", LocalDateTime.now(), object.id());
    }

    private record PendingObject(long id, long tenant, long version, String key, String profile, String original) {}
}

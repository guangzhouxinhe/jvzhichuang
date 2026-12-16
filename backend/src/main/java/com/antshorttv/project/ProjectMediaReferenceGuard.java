package com.antshorttv.project;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import java.net.URI;
import java.util.ArrayList;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class ProjectMediaReferenceGuard {
    private static final Pattern KEY = Pattern.compile("materials/[1-9][0-9]*/([1-9][0-9]*)/(?:images|videos)/.+");
    private static final Pattern RESULT = Pattern.compile("api/projects/([1-9][0-9]*)/(ai-(?:image|video)-results)/([1-9][0-9]*)(?:/.*)?");
    private final JdbcTemplate jdbc;

    public ProjectMediaReferenceGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void requireAvailable(String... sources) {
        var byProject = new TreeMap<Long, ArrayList<Runnable>>();
        for (String source : sources) {
            String path = mediaPath(source);
            var key = KEY.matcher(path);
            var result = RESULT.matcher(path);
            if (key.matches()) {
                long project = Long.parseLong(key.group(1));
                byProject.computeIfAbsent(project, ignored -> new ArrayList<>())
                    .add(() -> check("", "c.object_key=?", project, path));
            } else if (result.matches()) {
                long project = Long.parseLong(result.group(1));
                String route = result.group(2);
                long id = Long.parseLong(result.group(3));
                byProject.computeIfAbsent(project, ignored -> new ArrayList<>()).add(() -> {
                    if ("ai-video-results".equals(route)) {
                        // Resolve all result IDs sharing the queued key, not just its representative ID.
                        check(" join ai_video_result r on r.project_id=c.project_id and r.tenant_id=c.tenant_id"
                            + " and r.storage_path=c.object_key", "c.result_route='ai-video-results' and r.id=?", project, id);
                    } else {
                        check("", "c.result_route=? and c.result_id=?", project, route, id);
                    }
                });
            }
        }
        byProject.forEach((project, checks) -> {
            lock(project);
            checks.forEach(Runnable::run);
        });
    }

    public void requireImageResultAvailable(Long resultId) {
        if (resultId == null) return;
        for (Long projectId : jdbc.queryForList("select project_id from ai_image_result where id=?", Long.class, resultId)) {
            lock(projectId);
            check("", "c.result_route=? and c.result_id=?", projectId, "ai-image-results", resultId);
        }
    }

    // The source project row, not the destination project, serializes reference publication with queue creation.
    private void lock(long projectId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Media reference publication requires a transaction");
        }
        jdbc.queryForList("select id from project where id=? for update", Long.class, projectId);
    }

    private void check(String join, String predicate, long projectId, Object... identity) {
        Object[] args = new Object[identity.length + 1];
        args[0] = projectId;
        System.arraycopy(identity, 0, args, 1, identity.length);
        // A locking read also sees tombstones committed while this transaction was waiting for the project row.
        if (!jdbc.queryForList("select c.id from project_cos_cleanup c" + join + " where c.project_id=? and " + predicate + " for update",
            Long.class, args).isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该素材已进入项目删除清理，不能新增引用。");
        }
    }

    static String mediaPath(String source) {
        if (source == null || source.isBlank()) return "";
        try {
            String path = URI.create(source.trim()).getPath();
            if (path == null) return "";
            return path.startsWith("/") ? path.substring(1) : path;
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }
}

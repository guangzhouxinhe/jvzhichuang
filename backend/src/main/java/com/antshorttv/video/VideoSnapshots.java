package com.antshorttv.video;

import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class VideoSnapshots {
    private VideoSnapshots() {}

    // The parent task is the sole owner of tenant/project identity.
    public static final String BODY = "coalesce((select s.request_snapshot_json from ai_video_task_snapshot s "
        + "where s.task_id=t.id),t.request_snapshot_json)";

    static void insert(JdbcTemplate jdbc, AiVideoTaskMapper mapper, AiVideoTaskEntity task) {
        requireTransaction();
        String body = task.requestSnapshotJson;
        if (required(task.providerCode)) require(task.id,body);
        // (0,0) enables all projects. Exact project entries remain in place for rollback.
        boolean split = body != null && jdbc.queryForObject("""
            select count(*) from ai_video_snapshot_rollout
            where (tenant_id=0 and project_id=0) or (tenant_id=? and project_id=?)
            """, Integer.class, task.tenantId, task.projectId) > 0;
        if (split) task.requestSnapshotJson = null;
        try {
            if (mapper.insert(task) != 1 || task.id == null) throw new IllegalStateException("Video task insert failed");
            if (split && jdbc.update("insert into ai_video_task_snapshot(task_id,request_snapshot_json) values (?,?)",
                task.id, body) != 1) throw new IllegalStateException("Video snapshot insert failed");
        } finally {
            task.requestSnapshotJson = body;
        }
    }

    static void load(AiVideoTaskMapper mapper, List<AiVideoTaskEntity> tasks) {
        if (tasks.isEmpty()) return;
        var bodies = new java.util.HashMap<Long,String>();
        var first = tasks.get(0);
        for (var row : mapper.snapshots(first.tenantId,first.projectId,tasks.stream().map(t -> t.id).toList()))
            bodies.put(row.id, require(row.id,row.requestSnapshotJson));
        for (var task : tasks) {
            if (!java.util.Objects.equals(first.tenantId,task.tenantId) || !java.util.Objects.equals(first.projectId,task.projectId))
                throw new IllegalArgumentException("Video snapshot batch crosses project boundary");
            task.requestSnapshotJson = bodies.getOrDefault(task.id, task.requestSnapshotJson);
        }
    }

    /** Caller holds the task row lock and has checked the execution claim. Never recreate missing evidence. */
    public static void replaceLocked(JdbcTemplate jdbc, long id, String expected, String replacement) {
        requireTransaction();
        var split = jdbc.queryForList("select request_snapshot_json from ai_video_task_snapshot where task_id=? for update",
            String.class, id);
        String current = split.isEmpty() ? jdbc.queryForObject(
            "select request_snapshot_json from ai_video_task where id=? for update",String.class,id) : split.get(0);
        if (!require(id,current).equals(expected)) throw new IllegalStateException("Video snapshot changed: " + id);
        if (current.equals(require(id,replacement))) return;
        String sql = split.isEmpty()
            ? "update ai_video_task set request_snapshot_json=?,updated_at=current_timestamp where id=?"
            : "update ai_video_task_snapshot set request_snapshot_json=? where task_id=?";
        if (jdbc.update(sql,replacement,id) != 1) throw new IllegalStateException("Video snapshot update failed: " + id);
    }

    static boolean required(String provider) {
        return "GPTPROTO".equals(provider) || "SAND_AI".equals(provider)
            || (provider != null && com.antshorttv.ai.VolcengineProviderCodes.isArk(provider));
    }

    public static String require(Long id, String body) {
        if (body != null && !body.isBlank()) return body;
        LoggerFactory.getLogger(VideoSnapshots.class).error("Missing video request snapshot: task={}",id);
        throw new IllegalStateException("Missing video request snapshot: " + id);
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Video snapshot write outside transaction");
    }
}

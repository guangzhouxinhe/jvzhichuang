package com.antshorttv.script;

import com.antshorttv.material.MediaCoverDeliveryService;
import com.antshorttv.material.MediaPlaybackService.ResourceKind;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

record EpisodeOverview(JdbcTemplate db, ObjectMapper json) {
    record Result(List<Card> episodes, List<Parse> history) {}
    record Parse(int episodeNo, String status, LocalDateTime createdAt) {}
    record Card(Long episodeId, int episodeNo, String title, int total, int ready, boolean selected,
                Long versionId, String cover, BigDecimal parsePoints, BigDecimal imagePoints, BigDecimal videoPoints) {}

    private static class Stats {
        final ScriptEpisodeSummaryResponse episode;
        int total, ready;
        boolean selected;
        Long version;
        String cover, frame;
        BigDecimal parse = BigDecimal.ZERO, image = BigDecimal.ZERO, video = BigDecimal.ZERO;

        Stats(ScriptEpisodeSummaryResponse episode) { this.episode = episode; }
        Card card() {
            return new Card(episode.episodeId(), episode.episodeNo(), episode.title(), total, ready, selected,
                version, cover == null ? frame : cover, parse, image, video);
        }
    }

    Result load(Long tenant, Long project, Long script, List<ScriptEpisodeSummaryResponse> episodes) {
        if (episodes.isEmpty()) return new Result(List.of(), List.of());
        Map<Long,Stats> byId = new LinkedHashMap<>();
        Map<Integer,Stats> byNo = new LinkedHashMap<>();
        for (var episode : episodes) {
            var stats = new Stats(episode);
            if (episode.episodeId() != null) byId.put(episode.episodeId(), stats);
            byNo.put(episode.episodeNo(), stats);
        }
        db.query("""
            select s.id,s.episode_id,s.episode_no,s.first_frame_url,s.current_video_url,s.current_shot_video_url,
                   r.id result_id,r.cover_url
              from storyboard s left join ai_video_result r on r.id=(
                select v.id from ai_video_result v join ai_video_task t on t.id=v.task_id
                 and t.tenant_id=v.tenant_id and t.project_id=v.project_id and t.deleted_at is null
                where v.tenant_id=s.tenant_id and v.project_id=s.project_id and v.storyboard_id=s.id
                  and v.status='ACTIVE' order by (v.id=s.current_video_result_id) desc,v.id desc limit 1)
             where s.tenant_id=? and s.project_id=? and s.script_id=? and s.deleted_at is null
             order by s.shot_no,s.id
            """, (RowCallbackHandler) r -> {
                var id = r.getObject("episode_id",Long.class);
                var item = id == null ? byNo.get(r.getInt("episode_no")) : byId.get(id);
                if (item == null) return;
                item.total++;
                boolean selected = present(r.getString("current_video_url")) || present(r.getString("current_shot_video_url"));
                item.selected |= selected;
                Long result = r.getObject("result_id",Long.class);
                if (selected || result != null) item.ready++;
                if (item.cover == null && result != null) item.cover = MediaCoverDeliveryService.coverUrl(
                    project, result, ResourceKind.AI_VIDEO_RESULT, r.getString("cover_url"));
                if (item.frame == null) item.frame = MediaCoverDeliveryService.storyboardFirstFrameUrl(
                    project, r.getLong("id"), r.getString("first_frame_url"));
            }, tenant, project, script);
        db.query("""
            select id,episode_no from episode_video_version where tenant_id=? and project_id=? and status='ACTIVE'
             order by is_current desc,version_no desc
            """, (RowCallbackHandler) r -> {
                var item = byNo.get(r.getInt("episode_no"));
                if (item != null && item.version == null) item.version = r.getLong("id");
            }, tenant, project);

        var history = new ArrayList<Parse>();
        db.query("""
            select o.redacted_input_json,e.status,e.created_at,
                   (select sum(p.settled_points) from ai_point_reservation p
                     where p.tenant_id=e.tenant_id and p.execution_id=e.id) points
              from script_ai_operation o join ai_execution_task e on e.id=o.execution_id
               and e.tenant_id=o.tenant_id and e.project_id=o.project_id
             where o.tenant_id=? and o.project_id=? and o.script_id=? and o.operation_type='STORYBOARD_BREAKDOWN'
             order by e.id desc
            """, (RowCallbackHandler) r -> {
                var input = r.getString("redacted_input_json");
                if (input == null) return;
                Stats item;
                try {
                    item = byId.get(json.readTree(input).path("episodeId").asLong());
                } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
                    return;
                }
                if (item == null) return;
                var points = r.getBigDecimal("points");
                if (points != null) item.parse = item.parse.add(points);
                history.add(new Parse(item.episode.episodeNo(),r.getString("status"),r.getObject("created_at",LocalDateTime.class)));
            }, tenant, project, script);
        // Keep charges for replaced boards, but never allocate shared project assets to an episode.
        db.query("""
            select s.episode_id,s.episode_no,t.kind,sum(p.settled_points) points
              from (
                select storyboard_id board,execution_id,'video' kind from ai_video_task where tenant_id=? and project_id=?
                union all
                select target_id,execution_id,'image' from ai_image_task where tenant_id=? and project_id=? and target_type='STORYBOARD'
              ) t join storyboard s on s.id=t.board join ai_point_reservation p on p.execution_id=t.execution_id
               and p.tenant_id=s.tenant_id
             where s.tenant_id=? and s.project_id=? and s.script_id=?
             group by s.episode_id,s.episode_no,t.kind
            """, (RowCallbackHandler) r -> {
                var id = r.getObject("episode_id",Long.class);
                var item = id == null ? byNo.get(r.getInt("episode_no")) : byId.get(id);
                var points = r.getBigDecimal("points");
                if (item == null || points == null) return;
                if ("video".equals(r.getString("kind"))) item.video = item.video.add(points);
                else item.image = item.image.add(points);
            }, tenant, project, tenant, project, tenant, project, script);
        return new Result(byNo.values().stream().map(Stats::card).toList(), history);
    }

    private static boolean present(String value) { return value != null && !value.isBlank(); }
}

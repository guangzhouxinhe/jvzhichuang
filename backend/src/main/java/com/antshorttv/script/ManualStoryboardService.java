package com.antshorttv.script;

import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.ai.ProjectAiConfigService;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.security.TenantContext;
import com.antshorttv.workflowagent.run.WorkflowAgentExecutionPlan;
import com.antshorttv.workflowagent.run.WorkflowAgentRunner;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ManualStoryboardService {
    record Episode(long id, int episodeNo, String busy, boolean existing, boolean video) {
        String skip() {
            return busy != null ? busy : video ? "已有视频" : existing ? "已有分镜" : null;
        }
    }
    record Scope(long scriptVersionId, List<Episode> episodes) {
        Episode episode(long id) {
            return episodes.stream().filter(e -> e.id == id).findFirst().orElseThrow(() -> invalid("请选择当前剧本的有效剧集。"));
        }
    }
    record Frozen(StoryboardOptions options, WorkflowAgentExecutionPlan plan) {}
    public record EstimateInput(Long textModelId, String skill, List<Long> episodes, WorkflowAgentExecutionPlan plan) {}
    @org.springframework.beans.factory.annotation.Autowired private ScriptMapper scripts;
    @org.springframework.beans.factory.annotation.Autowired private PropProductionService projects;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.rbac.ProjectPermissionGuard permissions;

    public void checkRetry(com.antshorttv.execution.AiExecutionTaskEntity task) {
        var tenant=task.tenantId;
        var project=task.projectId;
        projects.lockProject(tenant,project);
        var type=db.queryForObject("select operation_type from script_ai_operation where id=? and tenant_id=? and project_id=?",
            String.class,task.businessId,tenant,project);
        if ("STORYBOARD_BREAKDOWN".equals(type)) {
            permissions.require(tenant,project,"STORYBOARD:AI_BREAKDOWN");
            var script=scripts.selectCurrentByProject(tenant,project);
            if (script==null) throw invalid("当前剧本不存在。");
            var episodes=db.queryForList("""
                select g.episode_id from storyboard_generation_admission g
                  join script_episode e on e.id=g.episode_id and e.content_fingerprint=g.source_fingerprint
                  join script_ai_operation o on o.execution_id=g.execution_id and o.script_version_id=e.script_version_id
                where g.tenant_id=? and g.project_id=? and g.execution_id=? for update
                """,Long.class,tenant,project,task.id);
            if (episodes.size()!=1) throw invalid("原任务已被替代或剧本已变更，请从分镜页重新提交。");
            var ep=scope(tenant,project,script.getId(),script.getCurrentVersionId()).episode(episodes.get(0));
            if (ep.skip()!=null) throw invalid(ep.skip()+"，请从分镜页确认。");
        } else if (List.of("SCOPED_ASSET_REEXTRACTION","SCRIPT_EPISODE_ASSETS","ASSET_NORMALIZATION").contains(type))
            requireIdle(tenant,project,true);
    }

    public EstimateInput estimate(TenantContext context,Long project,com.fasterxml.jackson.databind.JsonNode data,boolean batch) {
        var script=scripts.selectCurrentByProject(context.tenantId(),project);
        if (script==null) throw invalid("请先完成全剧解析。");
        var scope=scope(context.tenantId(),project,script.getId(),script.getCurrentVersionId());
        var options=json.convertValue(data.get("options"),StoryboardOptions.class);
        var frozen=freeze(context,project,scope.scriptVersionId(),options);
        var ids=new java.util.LinkedHashSet<Long>();
        if (batch) {
            for (var id:data.path("episodeIds")) {
                var ep=scope.episode(id.asLong());
                if (ep.skip()==null) ids.add(ep.id());
            }
        } else {
            var ep=scope.episode(data.path("episodeId").asLong());
            if (ep.busy()!=null) throw invalid(ep.busy());
            ids.add(ep.id());
        }
        if (ids.isEmpty()) throw invalid("无可提交的剧集，请重新选择。");
        return new EstimateInput(frozen.options.textModelId(),frozen.options.skill(),List.copyOf(ids),frozen.plan);
    }
    private final JdbcTemplate db;
    private final ProjectAiConfigService configs;
    private final AiModelRouter router;
    private final WorkflowAgentRunner runner;
    private final ObjectMapper json;

    ManualStoryboardService(JdbcTemplate db, ProjectAiConfigService configs, AiModelRouter router,
                            @Lazy WorkflowAgentRunner runner, ObjectMapper json) {
        this.db=db;
        this.configs=configs;
        this.router=router;
        this.runner=runner;
        this.json=json;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR,message);
    }

    void requireIdle(Long tenant, Long project, boolean startingExtraction) {
        String types = startingExtraction ? "('STORYBOARD_BREAKDOWN')" : "('SCOPED_ASSET_REEXTRACTION','ASSET_NORMALIZATION','SCRIPT_EPISODE_ASSETS')";
        if (!db.queryForList("""
            select o.id from script_ai_operation o join ai_execution_task x on x.id=o.execution_id
            where o.tenant_id=? and o.project_id=? and x.status in ('PENDING','RUNNING') and o.operation_type in
            """ + types + " limit 1",Long.class,tenant,project).isEmpty()) {
            throw invalid(startingExtraction ? "有分镜解析正在排队或执行，暂不能重提取资产。" : "资产正在重提取或归一，暂不能解析分镜。");
        }
    }

    Scope scope(Long tenant, Long project, Long script, Long version) {
        requireIdle(tenant,project,false);
        var statuses = db.queryForList("""
            select t.status from script_analysis_task t join script s on s.id=t.script_id and s.current_version_id=t.script_version_id
            where t.tenant_id=? and t.project_id=? and t.script_id=? and t.script_version_id=? and s.deleted_at is null
            order by t.id desc limit 1
            """,String.class,tenant,project,script,version);
        if (statuses.isEmpty() || !List.of("COMPLETED","SUCCEEDED").contains(statuses.get(0)))
            throw invalid("请先完成当前版本的全剧解析。");
        List<Episode> episodes = db.query("""
            select ep.id,ep.episode_no,ep.script_version_id,
              exists(select 1 from script_episode_summary s where s.tenant_id=ep.tenant_id and s.episode_id=ep.id) summarized,
              exists(select 1 from script_episode_asset_analysis a where a.tenant_id=ep.tenant_id and a.episode_id=ep.id
                and a.content_fingerprint=ep.content_fingerprint) analyzed,
              exists(select 1 from storyboard b where b.project_id=ep.project_id and b.tenant_id=ep.tenant_id
                and (b.episode_id=ep.id or (b.episode_id is null and b.script_id=ep.script_id and b.episode_no=ep.episode_no))
                and b.deleted_at is null) has_board,
              exists(select 1 from storyboard b join ai_video_task v on v.storyboard_id=b.id
                where b.project_id=ep.project_id and b.tenant_id=ep.tenant_id and (b.episode_id=ep.id or
                  (b.episode_id is null and b.script_id=ep.script_id and b.episode_no=ep.episode_no))
                and v.status in ('SUCCEEDED','PENDING','RUNNING','SUBMITTED','GENERATING')) has_video,
              (select concat('成员 ',o.created_by,case when x.status='PENDING' then ' 排队中' else ' 解析中' end)
                from storyboard_generation_admission g join ai_execution_task x on x.id=g.execution_id
                join script_ai_operation o on o.execution_id=x.id
                where g.tenant_id=ep.tenant_id and g.project_id=ep.project_id and g.episode_id=ep.id
                and x.status in ('PENDING','RUNNING') limit 1) busy
            from script_episode ep where ep.tenant_id=? and ep.project_id=? and ep.script_id=?
            and ep.status='ACTIVE' and ep.retired_at is null order by ep.episode_no
            """,(rs,i) -> {
                if (!Objects.equals(version,rs.getLong("script_version_id")) || !rs.getBoolean("summarized") || !rs.getBoolean("analyzed"))
                    throw invalid("第"+rs.getInt("episode_no")+"集梗概或资产未就绪，请先完成全剧解析。");
                return new Episode(rs.getLong("id"),rs.getInt("episode_no"),rs.getString("busy"),
                    rs.getBoolean("has_board"),rs.getBoolean("has_video"));
            },tenant,project,script);
        if (episodes.isEmpty()) throw invalid("没有可解析的剧集。");
        return new Scope(version,episodes);
    }

    Frozen freeze(TenantContext context, Long project, Long version, StoryboardOptions request) {
        var r = request == null ? new StoryboardOptions(null,null,null,null,null,null) : request;
        if (r.scriptVersionId()!=null && !version.equals(r.scriptVersionId())) throw invalid("剧本版本已变更，请重新预估。");
        Long tenant=context.tenantId(), user=context.userId();
        Long text=r.textModelId()!=null ? r.textModelId() : configs.productionModel(tenant,project,user,"TEXT");
        Long video=r.videoModelId()!=null ? r.videoModelId() : configs.productionModel(tenant,project,user,"VIDEO");
        if (text==null || video==null) throw invalid("请选择可用的文本和目标视频模型。");
        router.route(text,"TEXT");
        var config=router.route(video,"VIDEO").model().getConfigJson();
        int seconds=r.maxSeconds()==null ? 15 : r.maxSeconds();
        String ref=r.skill()!=null ? r.skill() : configs.storyboardSkill(tenant,project,user);
        var plan=runner.freezeStoryboard(tenant,ref);
        try {
            var duration=json.readTree(config==null ? "{}" : config).path("videoGeneration").path("duration");
            if (!List.of(15,20,30,45).contains(seconds) || seconds>duration.path("max").asInt(15)
                || seconds<duration.path("min").asInt()) throw invalid("目标视频模型不支持该分镜时长，请重新选择。");
            if (seconds>15 && ref.startsWith("team:") && plan.skillSnapshots().stream()
                .anyMatch(s -> s.tenantId()!=null && s.content().matches("(?is).*15\\s*(秒|s).*")))
                throw invalid("团队 Skill 含固定 15 秒规则，请先更新或改选其他方案。");
            String revision=java.util.UUID.nameUUIDFromBytes(json.writeValueAsBytes(plan)).toString();
            if (r.revision()!=null && !r.revision().equals(revision)) throw invalid("分镜方案已更新，请重新预估。");
            return new Frozen(new StoryboardOptions(ref,text,video,seconds,version,revision),plan);
        } catch (JsonProcessingException e) {
            throw invalid("无法读取分镜方案或目标视频模型配置。");
        }
    }

    void save(Long operation, Frozen frozen) {
        try {
            db.update("insert into storyboard_operation_snapshot(operation_id,plan_json) values (?,?)",
                operation,json.writeValueAsString(frozen));
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    Frozen load(Long operation) {
        return db.queryForList("select plan_json from storyboard_operation_snapshot where operation_id=?",String.class,operation)
            .stream().findFirst().map(value -> {
                try { return json.readValue(value,Frozen.class); }
                catch (JsonProcessingException e) { throw new IllegalStateException(e); }
            }).orElse(null);
    }
}

package com.antshorttv.video;

import com.antshorttv.common.*;
import com.antshorttv.execution.*;
import com.antshorttv.querycache.QueryResultCache;
import com.antshorttv.project.ProjectProductionAdmission;
import org.springframework.jdbc.core.JdbcTemplate;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.script.StoryboardMapper;
import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class VideoEnhanceTaskService {
    static final String SCENE = "video_enhance";
    private final VideoEnhanceTaskMapper tasks;
    private final AiVideoResultMapper results;
    private final AiVideoTaskMapper videos;
    private final StoryboardMapper boards;
    private final AiExecutionService executions;
    private final AiExecutionTaskMapper executionMapper;
    private final ProjectPermissionGuard permissions;
    private final MpsEnhanceClient cloud;
    private final TransactionTemplate tx;
    private final QueryResultCache cache;
    private final ObjectStorageKeyFactory keys;
    private final long upscale480, upscale, nativeHd;
    private final JdbcTemplate jdbc;

    void lockProject(long tenant, long project) {
        ProjectProductionAdmission.lockWritable(jdbc, tenant, project);
    }

    VideoEnhanceTaskService(VideoEnhanceTaskMapper tasks, AiVideoResultMapper results, AiVideoTaskMapper videos,
        StoryboardMapper boards, AiExecutionService executions, AiExecutionTaskMapper executionMapper,
        ProjectPermissionGuard permissions, MpsEnhanceClient cloud, TransactionTemplate tx, QueryResultCache cache,
        ObjectStorageKeyFactory keys, @Value("${video-enhance.upscale-480-template:1880208}") long upscale480,
        @Value("${video-enhance.upscale-template:1879556}") long upscale,
        @Value("${video-enhance.native-template:1879557}") long nativeHd, JdbcTemplate jdbc) {
        this.jdbc=jdbc;
        this.tasks=tasks; this.results=results; this.videos=videos; this.boards=boards; this.executions=executions;
        this.executionMapper=executionMapper; this.permissions=permissions; this.cloud=cloud; this.tx=tx;
        this.cache=cache; this.keys=keys; this.upscale480=upscale480; this.upscale=upscale; this.nativeHd=nativeHd;
    }

    private long access(long tenant, long project, boolean write) {
        var context = permissions.require(tenant, project, "AI_VIDEO_TASK:VIEW");
        if (write) {
            permissions.require(tenant, project, "AI_VIDEO_TASK:CREATE");
            permissions.require(tenant, project, "AI_SERVICE:USE");
        }
        return context.userId();
    }

    AiVideoResultEntity source(long tenant, long project, long id, boolean lock) {
        var query = new QueryWrapper<AiVideoResultEntity>().eq("tenant_id",tenant).eq("project_id",project)
            .eq("id",id).eq("status","ACTIVE");
        var source = results.selectOne(lock ? query.last("for update") : query);
        if (source == null || source.storyboardId == null || boards.selectActive(tenant,project,source.storyboardId)==null)
            throw new BusinessException(ErrorCode.NOT_FOUND,"源视频或分镜已不存在。");
        var video = videos.selectById(source.taskId);
        if (video == null || video.deletedAt != null || !Objects.equals(video.tenantId,tenant)
            || !Objects.equals(video.projectId,project) || !Objects.equals(video.storyboardId,source.storyboardId)
            || source.storagePath == null || !source.storagePath.startsWith("materials/"+tenant+"/"+project+"/videos/"))
            throw invalid("源视频未存入当前项目，无法增强。");
        keys.objectKey(source.storagePath);
        if ("VIDEO_ENHANCE".equals(source.processingType)) throw invalid("此版本已经增强，请选择原视频。");
        return source;
    }

    private static BusinessException invalid(String text) { return new BusinessException(ErrorCode.VALIDATION_ERROR,text); }
    private static void checkKey(String key) {
        if (key == null || key.isBlank() || key.length()>128) throw invalid("缺少有效的请求标识。");
    }
    private MpsEnhanceClient.Media inspect(String key) {
        MpsEnhanceClient.Media media;
        try { media=cloud.inspect(key); }
        catch (IllegalStateException error) { throw invalid(error.getMessage()); }
        int side=Math.min(media.width(),media.height());
        if (side<=0 || side>1080 || media.duration().signum()<=0) throw invalid("当前仅支持短边不超过 1080 的有效视频。");
        return media;
    }
    public record Preview(int width,int height,BigDecimal duration,boolean upscale) {}
    Preview preview(long tenant,long project,long id) {
        access(tenant,project,true);
        var media=inspect(source(tenant,project,id,false).storagePath);
        return new Preview(media.width(),media.height(),media.duration(),Math.min(media.width(),media.height())<1080);
    }

    Response create(long tenant,long project,long id,String key) {
        long user=access(tenant,project,true);
        checkKey(key);
        var original=source(tenant,project,id,false);
        var media=inspect(original.storagePath);
        return tx.execute(status -> {
            lockProject(tenant,project);
            var source=source(tenant,project,id,true);
            if (!original.storagePath.equals(source.storagePath)) throw invalid("视频来源已变化，请重新预览。");
            var existing=tasks.selectOne(scope(tenant,project).eq("source_result_id",id).last("for update"));
            if (existing!=null) return response(existing,user);
            var task=new VideoEnhanceTaskEntity();
            task.tenantId=tenant; task.projectId=project; task.storyboardId=source.storyboardId;
            task.sourceResultId=id; task.clientKey=key; task.createdBy=user; task.inputKey=source.storagePath;
            task.sourceWidth=media.width(); task.sourceHeight=media.height(); task.sourceDuration=media.duration();
            task.hasAudio=media.audio(); task.providerFailed=false;
            task.definition=switch (Math.min(media.width(),media.height())) {
                case 480 -> upscale480;
                case 1080 -> nativeHd;
                default -> upscale;
            };
            if (task.definition<=0) throw invalid("请先配置画质增强模板。");
            task.createdAt=task.updatedAt=LocalDateTime.now(); task.deadlineAt=task.createdAt.plusHours(6);
            tasks.insert(task);
            var execution=executions.create(new AiExecutionCreateCommand(tenant,user,project,SCENE,
                "VIDEO_ENHANCE","VIDEO_ENHANCE",task.id,null,"ENHANCE_SUBMIT","video-enhance:"+task.id,
                UUID.randomUUID().toString(),true,"{\"sourceResultId\":"+id+",\"definition\":"+task.definition+"}"));
            task.executionId=execution.id;
            tasks.updateById(task);
            invalidate(task);
            return response(task,user,execution,null);
        });
    }

    private QueryWrapper<VideoEnhanceTaskEntity> scope(long tenant,long project) {
        return new QueryWrapper<VideoEnhanceTaskEntity>().eq("tenant_id",tenant).eq("project_id",project);
    }
    VideoEnhanceTaskEntity require(long tenant,long project,long id) {
        var task=tasks.selectOne(scope(tenant,project).eq("id",id));
        if (task==null) throw new BusinessException(ErrorCode.NOT_FOUND,"画质增强任务不存在。");
        return task;
    }
    public Response retry(long tenant,long project,long id,String key) {
        long user=access(tenant,project,true);
        checkKey(key);
        var existing=require(tenant,project,id);
        if (!Objects.equals(existing.createdBy,user)) throw new BusinessException(ErrorCode.FORBIDDEN,"只能重试自己的画质增强任务。");
        return tx.execute(status -> {
            lockProject(tenant,project);
            var execution=executions.requireTaskForUpdate(existing.executionId);
            var task=tasks.selectOne(scope(tenant,project).eq("id",id).last("for update"));
            if (key.equals(task.retryKey) || !List.of("FAILED","TIMED_OUT").contains(execution.status)) return response(task,user);
            if (task.uncertain()) throw invalid("腾讯云提交结果待核对，已暂停重复提交。");
            source(tenant,project,task.sourceResultId,false);
            var update=new UpdateWrapper<VideoEnhanceTaskEntity>().eq("id",id).set("retry_key",key)
                .set("deadline_at",LocalDateTime.now().plusHours(6)).set("updated_at",LocalDateTime.now());
            if (Boolean.TRUE.equals(task.providerFailed)) {
                update.set("session_id",null).set("provider_task_id",null).set("provider_failed",false).set("output_key",null);
            }
            tasks.update(null,update);
            executions.retry(task.executionId);
            invalidate(task);
            return response(tasks.selectById(id),user);
        });
    }

    List<Response> list(long tenant,long project,List<Long> boards) {
        long user=access(tenant,project,false);
        if (boards.isEmpty() || boards.size()>100 || boards.stream().anyMatch(id->id==null || id<=0))
            throw invalid("分镜查询范围不正确。");
        var rows=tasks.selectList(scope(tenant,project).in("storyboard_id",boards).orderByDesc("id"));
        if (rows.isEmpty()) return List.of();
        var jobs=executionMapper.selectBatchIds(rows.stream().map(t->t.executionId).toList()).stream()
            .collect(Collectors.toMap(e->e.id,e->e));
        var ids=rows.stream().map(t->t.resultId).filter(Objects::nonNull).toList();
        Map<Long,AiVideoResultEntity> outputs=ids.isEmpty()?Map.of():results.selectBatchIds(ids).stream()
            .filter(r->"ACTIVE".equals(r.status) && r.tenantId==tenant && r.projectId==project)
            .collect(Collectors.toMap(r->r.id,r->r));
        return rows.stream().filter(t->jobs.containsKey(t.executionId)).map(t->response(t,user,jobs.get(t.executionId),
            t.resultId==null?null:outputs.get(t.resultId))).toList();
    }
    void invalidate(VideoEnhanceTaskEntity task) {
        cache.invalidateAfterCommit(QueryResultCache.Scope.tenant(task.tenantId),QueryResultCache.Region.TASKS);
        cache.invalidateProjectAfterCommit(task.tenantId,task.projectId,QueryResultCache.Region.ANALYSIS);
    }
    private Response response(VideoEnhanceTaskEntity task,long user) {
        return response(task,user,executions.requireTask(task.executionId),task.resultId==null?null:
            results.selectActive(task.tenantId,task.projectId,task.resultId));
    }
    private Response response(VideoEnhanceTaskEntity task,long user,AiExecutionTaskEntity job,AiVideoResultEntity result) {
        String state="PENDING".equals(job.status) && task.providerTaskId!=null?"RUNNING":job.status;
        boolean failed=List.of("FAILED","TIMED_OUT").contains(state);
        String error=task.uncertain()?"腾讯云提交结果待核对，已暂停重复提交。":job.errorMessage;
        return new Response(task.id,job.id,task.storyboardId,task.sourceResultId,state,job.progress,job.phase,
            failed?error:null,failed && !task.uncertain() && user==task.createdBy,
            result==null?null:AiVideoResultResponse.fromBrowser(result));
    }
    public record Response(Long id,Long executionId,Long storyboardId,Long sourceResultId,String status,
        Integer progress,String phase,String errorMessage,boolean retryable,AiVideoResultResponse result) {}
}

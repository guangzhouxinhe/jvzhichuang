package com.antshorttv.video;

import com.antshorttv.execution.*;
import com.antshorttv.material.MaterialFileAccessService;
import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class VideoEnhanceExecutionHandler extends AiExecutionHandler {
    private final VideoEnhanceTaskService service;
    private final VideoEnhanceTaskMapper tasks;
    private final AiExecutionTaskMapper jobs;
    private final AiVideoTaskMapper videos;
    private final AiVideoResultMapper results;
    private final AiVideoCoverService covers;
    private final ObjectStorageKeyFactory keys;
    private final MaterialFileAccessService files;
    private final MpsEnhanceClient cloud;
    private final TransactionTemplate tx;

    VideoEnhanceExecutionHandler(VideoEnhanceTaskService service, VideoEnhanceTaskMapper tasks, AiExecutionTaskMapper jobs,
        AiVideoTaskMapper videos, AiVideoResultMapper results, AiVideoCoverService covers, ObjectStorageKeyFactory keys,
        MaterialFileAccessService files, MpsEnhanceClient cloud, TransactionTemplate tx) {
        this.service=service; this.tasks=tasks; this.jobs=jobs; this.videos=videos; this.results=results;
        this.covers=covers; this.keys=keys; this.files=files; this.cloud=cloud; this.tx=tx;
    }
    @Override public String scene() { return VideoEnhanceTaskService.SCENE; }
    @Override public List<String> phases() { return List.of("ENHANCE_SUBMIT","ENHANCE_PROCESSING","ENHANCE_PUBLISH"); }
    @Override public AiExecutionRetryPolicy retryPolicy(Throwable failure) {
        return failure instanceof Stop ? AiExecutionRetryPolicy.none() : new AiExecutionRetryPolicy(3, Duration.ofSeconds(15));
    }
    private static class Stop extends RuntimeException { Stop(String message) { super(message); } }
    private <T> T owned(AiExecutionContext context, Supplier<T> action) {
        return owned(context,false,action);
    }
    private <T> T owned(AiExecutionContext context, boolean requireWritable, Supplier<T> action) {
        return tx.execute(status -> {
            if (requireWritable) service.lockProject(context.task().tenantId,context.task().projectId);
            if (context.claim()==null || jobs.lockActiveClaim(context.task().id,context.claim().claimToken())==null)
                throw new AiExecutionClaimLostException(context.task().id);
            return action.get();
        });
    }
    private void save(VideoEnhanceTaskEntity task,String phase,int progress) {
        task.updatedAt=LocalDateTime.now();
        tasks.updateById(task);
        jobs.update(null,new UpdateWrapper<AiExecutionTaskEntity>().eq("id",task.executionId)
            .set("phase",phase).set("progress",progress).set("updated_at",task.updatedAt));
        service.invalidate(task);
    }
    @Override public AiExecutionHandlerResult execute(AiExecutionContext context) {
        var job=context.task();
        var task=service.require(job.tenantId,job.projectId,job.businessId);
        if (!Objects.equals(task.executionId,job.id)) throw new Stop("增强任务执行记录不匹配。");
        var result=task.resultId==null?null:results.selectById(task.resultId);
        if (result!=null && List.of("ACTIVE","DELETED").contains(result.status))
            return new AiExecutionHandlerResult("AI_VIDEO_RESULT",result.id);
        var source=service.source(task.tenantId,task.projectId,task.sourceResultId,false);
        if (!task.inputKey.equals(source.storagePath)) throw new Stop("源视频已变化。");
        if (task.deadlineAt.isBefore(LocalDateTime.now())) throw new Stop("画质增强查询超时，请重试查询。");
        if (task.providerTaskId==null) {
            if (task.uncertain()) throw new Stop("腾讯云提交结果待核对，已暂停重复提交。");
            task.sessionId=UUID.randomUUID().toString();
            task.outputKey=keys.projectOriginal(task.tenantId,task.projectId,"videos",task.id,
                "enhance-"+task.sessionId,task.createdAt.toLocalDate(),"mp4");
            // Commit the attempt before sending: after a crash we must not resubmit a paid request.
            owned(context,true,()->{
                service.source(task.tenantId,task.projectId,task.sourceResultId,true);
                save(task,"ENHANCE_SUBMIT",10);
                return null;
            });
            try { task.providerTaskId=cloud.submit(task); }
            catch (RuntimeException error) { throw new Stop("腾讯云提交结果待核对，已暂停重复提交。"); }
            if (task.providerTaskId==null || task.providerTaskId.isBlank()) throw new Stop("腾讯云未返回任务编号，待核对。");
            owned(context,()->{ save(task,"ENHANCE_PROCESSING",35); return null; });
            throw new AiExecutionDeferredException("画质增强中。");
        }
        if (Boolean.TRUE.equals(task.providerFailed)) throw new Stop("腾讯云画质增强失败，请重试。");
        if (result==null) {
            var state=cloud.poll(task);
            if (state==MpsEnhanceClient.State.RUNNING) throw new AiExecutionDeferredException("画质增强中。");
            if (state==MpsEnhanceClient.State.FAILED) {
                task.providerFailed=true;
                owned(context,()->{ save(task,"ENHANCE_PROCESSING",35); return null; });
                throw new Stop("腾讯云画质增强失败，请重试。");
            }
            result=reserve(context,task,source);
        }
        var video=result;
        var cover=covers.prepareProcessed(videos.selectById(source.taskId),video);
        return owned(context,true,()->{
            service.source(task.tenantId,task.projectId,task.sourceResultId,true);
            video.status="ACTIVE"; video.updatedAt=LocalDateTime.now();
            results.updateById(video);
            covers.publish(cover);
            service.invalidate(task);
            return new AiExecutionHandlerResult("AI_VIDEO_RESULT",video.id);
        });
    }

    static void validateOutput(VideoEnhanceTaskEntity task, MpsEnhanceClient.Media media, long size) {
        double scale=1080.0/Math.min(task.sourceWidth,task.sourceHeight);
        if (size<=0 || Math.min(media.width(),media.height())!=1080
            || Math.abs(media.width()-task.sourceWidth*scale)>2 || Math.abs(media.height()-task.sourceHeight*scale)>2
            || media.duration().signum()<=0 || Math.abs(media.duration().subtract(task.sourceDuration).doubleValue())>0.5
            || task.hasAudio && !media.audio()) throw new IllegalStateException("增强后的视频尺寸、时长或音轨异常，已保留原片。");
    }
    private AiVideoResultEntity reserve(AiExecutionContext context, VideoEnhanceTaskEntity task, AiVideoResultEntity source) {
        var media=cloud.inspect(task.outputKey);
        long size=cloud.size(task.outputKey);
        validateOutput(task,media,size);
        return owned(context,true,()->{
            var video=new AiVideoResultEntity();
            video.tenantId=task.tenantId; video.projectId=task.projectId; video.taskId=source.taskId;
            video.storyboardId=task.storyboardId; video.executionId=task.executionId; video.sourceResultId=source.id;
            video.processingType="VIDEO_ENHANCE";
            video.processingMethod=Math.min(task.sourceWidth,task.sourceHeight)<1080?"ENHANCE_SR":"ENHANCE";
            video.processingQuality="1080p"; video.storagePath=task.outputKey; video.videoUrl=files.publicUrl(task.outputKey);
            video.fileSize=size; video.width=media.width(); video.height=media.height(); video.durationSeconds=media.duration();
            video.format="mp4"; video.isSelected=false; video.status="PROCESSING";
            video.createdAt=video.updatedAt=LocalDateTime.now();
            results.insert(video);
            task.resultId=video.id;
            save(task,"ENHANCE_PUBLISH",85);
            return video;
        });
    }
}

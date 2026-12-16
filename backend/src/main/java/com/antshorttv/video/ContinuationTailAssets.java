package com.antshorttv.video;

import com.antshorttv.avatar.ArkAssetPool;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.avatar.ArkAssetClient;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name="ai.video-continuation.ark-tail-enabled",havingValue="true")
class ContinuationTailAssets {
    private final JdbcTemplate db;
    private final ArkAssetPool pool;
    private final VideoTailClipRepository clips;
    ContinuationTailAssets(JdbcTemplate db,ArkAssetPool pool,VideoTailClipRepository clips) {
        this.db=db; this.pool=pool; this.clips=clips;
    }
    void reserve(long tenant,long project,long shot,VideoContinuationSettingsService.Settings choice) {
        db.update("delete from continuation_tail_reservation where tenant_id=? and project_id=? and storyboard_id=?",tenant,project,shot);
        if(choice.enabled()) db.update("insert into continuation_tail_reservation(tenant_id,project_id,storyboard_id,source_result_id,keep_audio,expires_at,next_check) values(?,?,?,?,?,?,current_timestamp)",tenant,project,shot,choice.sourceResultId(),choice.keepAudio(),LocalDateTime.now().plusMinutes(30));
    }
    private record Choice(long tenant,long project,long shot,long source,boolean audio) {}
    private record RunTail(long tenant,long project,long run,long shot,long source,boolean audio,long clip) {}

    boolean ready(long tenant,long project,VideoTailClipRepository.Ready clip) {
        return pool.activeTailVersion(tenant,project,clip.clipId())!=null;
    }

    void waitForRun(long tenant,long project,long run,long shot,VideoTailClipRepository.Ready clip) {
        db.update("""
            update video_continuation_step set tail_clip_id=?,tail_owner_key=?,tail_next_check=current_timestamp,
                tail_claim_token=null,tail_failure=null
            where run_id=? and storyboard_id=? and (tail_clip_id is null or tail_clip_id<>?)
            """,clip.clipId(),pool.tailKey(tenant,project,clip.clipId()),run,shot,clip.clipId());
    }

    private static final String RUN_WAITING = """
        from video_continuation_step s join video_continuation_run r on r.id=s.run_id
            join project p on p.id=r.project_id and p.tenant_id=r.tenant_id
        where r.active_slot=1 and r.status in ('PENDING','RUNNING') and p.deleted_at is null and p.status<>'ARCHIVED'
            and s.status in ('WAITING','PREPARING') and s.task_id is null and s.tail_failure is null
        """;
    @Scheduled(fixedDelay=5000) void prepareRuns() {
        var offers=db.query("select r.tenant_id,r.project_id,r.id,s.storyboard_id,s.source_result_id,s.keep_audio,s.tail_clip_id "
            +RUN_WAITING+" and s.tail_next_check<=current_timestamp order by s.tail_next_check,r.id limit 10",
            (r,i)->new RunTail(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getBoolean(6),r.getLong(7)));
        for(var c:offers) {
            String token=UUID.randomUUID().toString();
            int claimed=db.update("""
                update video_continuation_step set tail_claim_token=?,tail_next_check=?
                where run_id=? and storyboard_id=? and tail_clip_id=? and tail_failure is null
                    and status in ('WAITING','PREPARING') and task_id is null and tail_next_check<=current_timestamp
                """,token,LocalDateTime.now().plusMinutes(2),c.run,c.shot,c.clip);
            if(claimed==0) continue;
            String failure=null;
            try {
                requireRunClaim(c,token);
                var clip=clips.readyFor(c.tenant,c.project,c.shot,c.source,c.audio);
                if(clip!=null && clip.clipId()==c.clip && !ready(c.tenant,c.project,clip))
                    pool.prepareRunTail(c.tenant,c.project,c.clip,clip.objectKey(),()->requireRunClaim(c,token));
            } catch(ArkAssetPool.TailRejected rejected) {
                failure=rejected.getMessage();
            } catch(ArkAssetClient.ProviderException rejected) {
                if(rejected.definitive()) failure="参考视频入库被拒绝，请重试承接。";
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch(Exception retry) { /* Network, capacity and unknown outcomes remain pending. */ }
            db.update("""
                update video_continuation_step set tail_claim_token=null,tail_next_check=?,tail_failure=?
                where run_id=? and storyboard_id=? and tail_clip_id=? and tail_claim_token=?
                    and status in ('WAITING','PREPARING') and task_id is null
                """,LocalDateTime.now().plusSeconds(10),failure,c.run,c.shot,c.clip,token);
        }
    }

    private void requireRunClaim(RunTail c,String token) {
        if(db.queryForList("select s.run_id "+RUN_WAITING+"""
            and r.id=? and s.storyboard_id=? and s.source_result_id=? and s.keep_audio=? and s.tail_clip_id=?
            and s.tail_claim_token=? and s.tail_next_check>current_timestamp for update
            """, c.run,c.shot,c.source,c.audio,c.clip,token).isEmpty())
            throw new ArkAssetPool.Waiting("承接步骤已取消、暂停或变更。");
    }

    @Scheduled(fixedDelay=5000) void prepare() {
        var choices=db.query("select * from continuation_tail_reservation where not ready and failure is null and expires_at>current_timestamp and next_check<=current_timestamp order by next_check limit 10",(r,i)->new Choice(r.getLong("tenant_id"),r.getLong("project_id"),r.getLong("storyboard_id"),r.getLong("source_result_id"),r.getBoolean("keep_audio")));
        for(var c:choices) {
            var clip=clips.readyFor(c.tenant,c.project,c.shot,c.source,c.audio);
            String where=" where tenant_id=? and project_id=? and storyboard_id=? and source_result_id=? and keep_audio=? and expires_at>current_timestamp";
            String token=UUID.randomUUID().toString();
            if(db.update("update continuation_tail_reservation set next_check=?,owner_key=?,claim_token=?"+where+
                " and not ready and failure is null and next_check<=current_timestamp",
                LocalDateTime.now().plusSeconds(clip==null?10:120),clip==null?null:pool.tailKey(c.tenant,c.project,clip.clipId()),
                clip==null?null:token,c.tenant,c.project,c.shot,c.source,c.audio)==0 || clip==null) continue;
            String claimed=where+" and claim_token=? and next_check>current_timestamp";
            var args=new Object[]{c.tenant,c.project,c.shot,c.source,c.audio,token};
            boolean ready=false;
            String failure=null;
            try {
                ready=pool.prepareTail(c.tenant,c.project,clip.clipId(),clip.objectKey(),()->{
                    if(db.queryForList("select storyboard_id from continuation_tail_reservation"+claimed+" for update",args).isEmpty())
                        throw new ArkAssetPool.Waiting("承接预留已变更或过期。");
                });
            } catch(ArkAssetPool.Waiting waiting) { /* Capacity and unknown submissions remain pending. */ }
            catch(ArkAssetPool.TailRejected rejected) { failure="参考视频入库失败，请重新确认承接"; }
            catch(ArkAssetClient.ProviderException rejected) {
                if(rejected.definitive()) failure="参考视频入库被拒绝，请重新确认承接";
            } catch(BusinessException blocked) { failure=blocked.getMessage(); }
            catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            catch(Exception unresolved) { /* Reconcile before retrying an uncertain creation. */ }
            db.update("update continuation_tail_reservation set ready=?,failure=?,next_check=?,claim_token=null"+claimed,
                ready,failure,LocalDateTime.now().plusSeconds(10),c.tenant,c.project,c.shot,c.source,c.audio,token);
        }
    }
    ArkAssetPool.ResourceVersion require(long tenant,long project,VideoTailClipRepository.Ready clip) {
        var resource=pool.activeTailVersion(tenant,project,clip.clipId());
        if(resource==null) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"参考视频未入库或已回收，请重新确认承接，待就绪后生成。");
        return resource;
    }
    VideoTailClipRepository.Status display(long tenant,long project,long shot,VideoTailClipRepository.Status clip) {
        if(!"READY".equals(clip.status()) || pool.activeTail(tenant,project,clip.id())!=null) return clip;
        var rows=db.queryForList("select failure from continuation_tail_reservation where tenant_id=? and project_id=? and storyboard_id=? and source_result_id=? and keep_audio=? and expires_at>current_timestamp",String.class,tenant,project,shot,clip.sourceResultId(),clip.keepAudio());
        String error=rows.isEmpty()?"参考视频未预留，请重新确认承接":rows.get(0);
        return new VideoTailClipRepository.Status(clip.id(),clip.sourceResultId(),clip.keepAudio(),error==null?"REGISTERING":"REGISTRATION_REQUIRED",clip.materialId(),error);
    }
}

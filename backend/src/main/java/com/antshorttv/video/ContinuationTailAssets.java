package com.antshorttv.video;

import com.antshorttv.avatar.ArkAssetPool;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import java.time.LocalDateTime;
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
    @Scheduled(fixedDelay=5000) void prepare() {
        var choices=db.query("select * from continuation_tail_reservation where not ready and failure is null and expires_at>current_timestamp and next_check<=current_timestamp order by next_check limit 10",(r,i)->new Choice(r.getLong("tenant_id"),r.getLong("project_id"),r.getLong("storyboard_id"),r.getLong("source_result_id"),r.getBoolean("keep_audio")));
        for(var c:choices) {
            var clip=clips.readyFor(c.tenant,c.project,c.shot,c.source,c.audio);
            String where=" where tenant_id=? and project_id=? and storyboard_id=? and source_result_id=? and keep_audio=? and expires_at>current_timestamp";
            var args=new Object[]{c.tenant,c.project,c.shot,c.source,c.audio};
            if(db.update("update continuation_tail_reservation set next_check=? ,owner_key=?"+where+" and next_check<=current_timestamp",LocalDateTime.now().plusSeconds(10),clip==null?null:pool.tailKey(c.tenant,c.project,clip.clipId()),c.tenant,c.project,c.shot,c.source,c.audio)==0 || clip==null) continue;
            try {
                if(pool.prepareTail(c.tenant,c.project,clip.clipId(),clip.objectKey())) db.update("update continuation_tail_reservation set ready=true"+where,args);
            } catch(ArkAssetPool.Waiting waiting) { /* Durable next_check retries capacity and unknown submission outcomes. */ }
            catch(Exception failure) { db.update("update continuation_tail_reservation set failure='参考视频入库失败，请重新确认承接'"+where,args); }
        }
    }
    String require(long tenant,long project,VideoTailClipRepository.Ready clip) {
        String id=pool.activeTail(tenant,project,clip.clipId());
        if(id==null) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"参考视频未入库或已回收，请重新确认承接，待就绪后生成。");
        return id;
    }
    VideoTailClipRepository.Status display(long tenant,long project,long shot,VideoTailClipRepository.Status clip) {
        if(!"READY".equals(clip.status()) || pool.activeTail(tenant,project,clip.id())!=null) return clip;
        var rows=db.queryForList("select failure from continuation_tail_reservation where tenant_id=? and project_id=? and storyboard_id=? and source_result_id=? and keep_audio=? and expires_at>current_timestamp",String.class,tenant,project,shot,clip.sourceResultId(),clip.keepAudio());
        String error=rows.isEmpty()?"参考视频未预留，请重新确认承接":rows.get(0);
        return new VideoTailClipRepository.Status(clip.id(),clip.sourceResultId(),clip.keepAudio(),error==null?"REGISTERING":"REGISTRATION_REQUIRED",clip.materialId(),error);
    }
}

package com.antshorttv.points;

import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.common.BusinessException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="ai.point-review.enabled",havingValue="true",matchIfMissing=true)
public class PointReviewWorker {
    private final JdbcTemplate jdbc;
    private final PointReviewService reviews;
    private ThreadPoolTaskScheduler scheduler;
    private static final org.slf4j.Logger log=LoggerFactory.getLogger(PointReviewWorker.class);
    public PointReviewWorker(JdbcTemplate jdbc,PointReviewService reviews) {this.jdbc=jdbc;this.reviews=reviews;}
    @PostConstruct void start() {
        scheduler=new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("point-review-");
        scheduler.setErrorHandler(e->log.warn("Point review dispatch failed: {}",e.getClass().getSimpleName()));
        scheduler.initialize();
        scheduler.scheduleWithFixedDelay(this::poll,Instant.now().plusSeconds(10),Duration.ofSeconds(2));
        scheduler.scheduleWithFixedDelay(this::scan,Instant.now().plusSeconds(30),Duration.ofMinutes(1));
    }
    @PreDestroy void stop() {if(scheduler!=null) scheduler.shutdown();}
    record Job(long id,long tenant,long execution,Long actor,String session,String revision,String action,String note,String evidence,String batchId) {}
    void poll() {
        var jobs=jdbc.query("""
            select id,tenant_id,execution_id,actor_id,session_id,revision,action,note,evidence,batch_id from point_review_job
            where status='PENDING' order by id limit 10
            """,(rs,i)->new Job(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getObject(4,Long.class),rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8),rs.getString(9),rs.getString(10)));
        for (var job:jobs) {
            if (Thread.currentThread().isInterrupted()) return;
            if (jdbc.update("update point_review_job set status='RUNNING',updated_at=now() where id=? and status='PENDING'",job.id)!=1) continue;
            String status="DONE",message;
            try {
                if (job.actor!=null) {
                    var expiry=reviews.session(job.actor,job.session);
                    if (expiry==null) throw PointReviewService.invalid();
                    var context=SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new UsernamePasswordAuthenticationToken(new AuthenticatedUser(job.actor,"",job.session,expiry),null,List.of()));
                    SecurityContextHolder.setContext(context);
                } else if (!"AUTO".equals(job.action)) throw PointReviewService.invalid();
                message=execute(job);
            } catch (BusinessException changed) {
                status="SKIPPED";message="权限、登录状态或复核依据已变化，请重新预览";
            } catch (RuntimeException error) {
                log.warn("Point review job {} failed: {}",job.id,error.getClass().getSimpleName());
                status="UNKNOWN";message="请核对复核记录及账户流水";
            } finally { SecurityContextHolder.clearContext(); }
            jdbc.update("update point_review_job set status=?,message=?,session_id=null,updated_at=now() where id=? and status='RUNNING'",status,message,job.id);
        }
    }
    private String execute(Job job) {
        String action=job.action,revision=job.revision;
        if (job.actor==null) {
            var v=reviews.automaticPreview(job.tenant,job.execution);
            action=v.action();revision=v.revision();
            if ("VIEW".equals(action)) throw PointReviewService.invalid();
            if (job.note.equals("5m") && "QUERY".equals(action)) return "WAIT";
            if (job.note.equals("24h") || job.note.equals("72h") || "MANUAL".equals(action)) {
                if (Set.of("24h","72h").contains(job.note)) reviews.escalate(job.tenant,job.execution,job.note);
                return "MANUAL";
            }
        }
        return reviews.process(job.tenant,job.execution,new PointReviewService.Decision(revision,action,
            job.actor==null?"自动复核 "+job.note:job.note,job.evidence,null),job.actor,job.batchId);
    }
    void scan() {
        jdbc.update("update point_review_job set status='UNKNOWN',session_id=null,message='处理被中断，请核查复核记录',updated_at=now() where status='RUNNING' and updated_at<now()-interval 15 minute");
        // A unique stage per reservation, even when more than one instance is polling.
        record Candidate(long id,long tenant,long execution,String stage) {}
        var candidates=jdbc.query("""
            select c.* from (select r.id,r.tenant_id,r.execution_id,
                case when r.updated_at<=now()-interval 72 hour then '72h' when r.updated_at<=now()-interval 24 hour then '24h'
                when r.updated_at<=now()-interval 2 hour then '2h' when r.updated_at<=now()-interval 30 minute then '30m' else '5m' end stage
                from ai_point_reservation r join ai_execution_task e on e.id=r.execution_id and e.tenant_id=r.tenant_id
                where r.id>=(select first_reservation_id from point_review_start) and r.status='SETTLEMENT_REVIEW_REQUIRED'
                and r.reserved_points>r.settled_points+r.released_points and r.updated_at<=now()-interval 5 minute
                and e.capability in ('IMAGE','VIDEO') and e.status in ('FAILED','CANCELED','TIMED_OUT','SUCCEEDED')
                and not exists(select 1 from script_settlement_review_action a where a.tenant_id=r.tenant_id and a.reservation_id=r.id and a.actor_id is not null)) c
            where not exists(select 1 from point_review_job j where j.tenant_id=c.tenant_id and j.execution_id=c.execution_id
                and (j.batch_id=concat('auto-',c.id,'-',c.stage) or j.status in ('PENDING','RUNNING')))
            order by c.id limit 30
            """,(rs,n)->new Candidate(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getString(4)));
        for (var c:candidates) jdbc.update("""
            insert into point_review_job(batch_id,tenant_id,execution_id,revision,action,note,status,created_at,updated_at)
            values(?,?,?,'','AUTO',?,'PENDING',now(),now()) on duplicate key update batch_id=batch_id
            ""","auto-"+c.id+"-"+c.stage,c.tenant,c.execution,c.stage);
    }
}

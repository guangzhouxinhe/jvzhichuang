package com.antshorttv.points;

import com.antshorttv.common.*;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.rbac.RequirePermission;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequirePermission("MENU:PRODUCTION_TASKS")
@RequestMapping("/api/tenants/{tenantId}/points/review")
public class PointReviewController {
    private final PointReviewService service;
    private final JdbcTemplate jdbc;
    private final CurrentPrincipal principal;
    private static final int MAX=500;
    public PointReviewController(PointReviewService service,JdbcTemplate jdbc,CurrentPrincipal principal) {
        this.service=service;this.jdbc=jdbc;this.principal=principal;
    }
    @GetMapping("/{execution}")
    public ApiResponse<PointReviewService.View> detail(@PathVariable long tenantId,@PathVariable long execution) {
        return ApiResponse.success(service.preview(tenantId,execution));
    }
    @PostMapping("/{execution}")
    public ApiResponse<String> decide(@PathVariable long tenantId,@PathVariable long execution,@RequestBody PointReviewService.Decision input) {
        return ApiResponse.success(service.decide(tenantId,execution,input));
    }
    public record Filter(boolean all,List<Long> ids,LocalDate from,LocalDate to,Long project,Long member) {}
    public record Row(long execution,String revision,String action,String reason,BigDecimal charge,BigDecimal frozen,String scene,String member,String project,
                      Long memberId,String issue,String provider,Long hours,boolean manualBatch) {}
    public record Item(long execution,String revision,String action) {}
    public record Batch(List<Item> items,String note,String evidence) {}
    public record Progress(long execution,String action,String status,String message) {}

    @PostMapping("/preview")
    public ApiResponse<List<Row>> preview(@PathVariable long tenantId,@RequestBody Filter filter) {
        service.reviewer(tenantId);
        String sql="""
            select e.id,r.scene,r.business_type,u.nickname,p.name,r.user_id,e.status,
                   timestampdiff(hour,r.created_at,now()),
            """+TeamPointService.ISSUE+"""
            from ai_point_reservation r
            join ai_execution_task e on e.id=r.execution_id and e.tenant_id=r.tenant_id
            left join project p on p.id=e.project_id and p.tenant_id=r.tenant_id
            left join app_user u on u.id=r.user_id
            where r.tenant_id=? and r.status='SETTLEMENT_REVIEW_REQUIRED' and r.reserved_points>r.settled_points+r.released_points
            """;
        var params=new ArrayList<Object>(List.of(tenantId));
        if (!filter.all()) {
            if (filter.ids()==null || filter.ids().isEmpty() || filter.ids().size()>MAX) throw PointReviewService.invalid();
            sql+=" and e.id in ("+String.join(",",Collections.nCopies(filter.ids().size(),"?"))+")";
            params.addAll(filter.ids());
        } else if (filter.ids()!=null) throw PointReviewService.invalid();
        if (filter.member()!=null) {sql+=" and r.user_id=?";params.add(filter.member());}
        if (filter.project()!=null) {sql+=" and e.project_id=?";params.add(filter.project());}
        if (filter.from()!=null) {sql+=" and e.created_at>=?";params.add(filter.from().atStartOfDay());}
        if (filter.to()!=null) {sql+=" and e.created_at<?";params.add(filter.to().plusDays(1).atStartOfDay());}
        record Candidate(long id,String scene,String member,String project,long memberId,String issue,long hours) {}
        var ids=jdbc.query(sql+" order by e.created_at desc,r.id desc limit "+(MAX+1),
            (rs,i)->new Candidate(rs.getLong(1),TeamPointService.usageScene(rs.getString(2),rs.getString(3)),rs.getString(4),rs.getString(5),
                rs.getLong(6),TeamPointService.issue(rs.getString(9),rs.getString(7)),rs.getLong(8)),params.toArray());
        if (ids.size()>MAX) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"每批最多 500 笔，请缩小日期或成员范围。");
        if (!filter.all() && ids.size()!=filter.ids().size()) throw PointReviewService.invalid();
        var rows=new ArrayList<Row>();
        for (var c:ids) {
            try {
                var v=service.preview(tenantId,c.id);
                rows.add(new Row(c.id,v.revision(),v.action(),v.reason(),v.charge(),v.frozen(),c.scene,c.member,c.project,
                    c.memberId,c.issue,v.provider(),c.hours,v.manualBatch()));
            } catch (BusinessException denied) {
                rows.add(new Row(c.id,null,"VIEW","无权查看或记录已变更",null,null,null,null,null,null,null,null,null,false));
            }
        }
        return ApiResponse.success(rows);
    }

    @Transactional
    @PostMapping("/batches")
    public ApiResponse<String> submit(@PathVariable long tenantId,@RequestBody Batch batch) {
        long actor=service.reviewer(tenantId);
        if (batch.items()==null || batch.items().isEmpty() || batch.items().size()>MAX || batch.note()==null
            || batch.note().isBlank() || batch.note().length()>500) throw PointReviewService.invalid();
        var first=batch.items().get(0);
        if (first==null || first.action==null) throw PointReviewService.invalid();
        boolean manual=PointReviewService.MANUAL_BATCH.contains(first.action);
        String evidence=batch.evidence()==null?"":batch.evidence().strip();
        if (evidence.length()>300 || ("WAIVE".equals(first.action) ? evidence.isBlank() : !evidence.isEmpty()))
            throw PointReviewService.invalid();
        var ids=new HashSet<Long>();
        String id=UUID.randomUUID().toString();
        for (Item item:batch.items()) {
            if (item==null || !ids.add(item.execution) || item.action==null
                || (manual ? !first.action.equals(item.action) : !PointReviewService.RULE_BATCH.contains(item.action))
                || item.revision==null || !item.revision.matches("[a-f0-9]{64}")) throw PointReviewService.invalid();
            if (manual) {
                var v=service.preview(tenantId,item.execution);
                if (!v.manualBatch() || !v.revision().equals(item.revision)) throw PointReviewService.invalid();
            }
            if (jdbc.update("""
                insert into point_review_job(batch_id,tenant_id,execution_id,actor_id,session_id,revision,action,note,evidence,status,created_at,updated_at)
                select ?,tenant_id,id,?,?,?,?,?,?,'PENDING',now(),now() from ai_execution_task where tenant_id=? and id=?
                """,id,actor,principal.require().sessionId(),item.revision,item.action,batch.note().strip(),evidence.isEmpty()?null:evidence,tenantId,item.execution)!=1)
                throw PointReviewService.invalid();
        }
        return ApiResponse.success(id);
    }

    @GetMapping("/batches/{id}")
    public ApiResponse<List<Progress>> progress(@PathVariable long tenantId,@PathVariable String id) {
        long actor=service.reviewer(tenantId);
        var rows=jdbc.query("""
            select execution_id,action,status,message from point_review_job where tenant_id=? and actor_id=? and batch_id=? order by id
            """,(rs,n)->new Progress(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4)),tenantId,actor,id);
        if (rows.isEmpty()) throw PointReviewService.invalid();
        return ApiResponse.success(rows);
    }
}

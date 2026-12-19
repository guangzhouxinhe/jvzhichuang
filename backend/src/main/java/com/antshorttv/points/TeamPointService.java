package com.antshorttv.points;

import com.antshorttv.ai.AiBusinessScene;
import com.antshorttv.security.TenantContextResolver;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.LocalDate;
import com.antshorttv.security.TenantContext;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamPointService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcTemplate jdbcTemplate;
    private final TenantContextResolver tenantContextResolver;
    private final PointAccountingService accountingService;

    public TeamPointService(
        JdbcTemplate jdbcTemplate,
        TenantContextResolver tenantContextResolver,
        PointAccountingService accountingService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantContextResolver = tenantContextResolver;
        this.accountingService = accountingService;
    }

    @Transactional
    public TeamPointAccountResponse account(Long tenantId) {
        tenantContextResolver.requireActiveMember(tenantId);
        accountingService.ensureAccount(tenantId);
        return readAccount(tenantId);
    }

    public TeamPointTransactionPageResponse transactions(Long tenantId, Integer current, Integer pageSize) {
        return transactions(tenantId, current, pageSize, null);
    }

    public TeamPointTransactionPageResponse transactions(
        Long tenantId, Integer current, Integer pageSize, TeamPointTransactionType transactionType
    ) {
        var viewer = tenantContextResolver.requireActiveMember(tenantId);
        int safeCurrent = current == null || current < 1 ? 1 : current;
        int safePageSize = pageSize == null || pageSize < 1 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        String filter = " where l.tenant_id = ? ";
        List<Object> parameters = new ArrayList<>();
        parameters.add(tenantId);
        if (!teamAccess(viewer)) {
            filter += " and l.user_id=? ";
            parameters.add(viewer.userId());
        }
        if (transactionType != null) {
            // Grant labels distinguish paid entitlements from manual/trial grants.
            filter += """
                 and (case when l.entry_type = 'GRANT' then
                     case when l.idempotency_key like 'order:%' or l.idempotency_key like 'subscription:%'
                         then 'ENTITLEMENT_GRANT' else 'ADJUST_GRANT' end
                     else l.entry_type end) = ?
                """;
            parameters.add(transactionType.name());
        }
        Long total = jdbcTemplate.queryForObject(
            "select count(*) from point_ledger l" + filter,
            Long.class,
            parameters.toArray()
        );
        parameters.add(safePageSize);
        parameters.add((safeCurrent - 1) * safePageSize);
        List<TeamPointTransactionResponse> records = jdbcTemplate.query("""
            select l.id, l.tenant_id, l.user_id, l.entry_type, l.amount, l.available_balance_after,
                   l.business_type, l.business_id, l.idempotency_key, l.description, l.created_at,
                   e.id as usage_execution_id, p.name as project_name,
                   coalesce(e.scene, r.scene) as usage_scene,
                   coalesce(e.business_type, r.business_type, l.business_type) as usage_business_type,
                   coalesce(e.business_id, r.business_id, l.business_id) as usage_business_id
              from point_ledger l
              left join ai_point_reservation r on r.id = l.reservation_id and r.tenant_id = l.tenant_id
              left join ai_execution_task e on e.id = coalesce(l.execution_id, r.execution_id)
                  and e.tenant_id = l.tenant_id
              left join project p on p.id = e.project_id and p.tenant_id = l.tenant_id
            """ + filter + """
             order by l.created_at desc, l.id desc
             limit ? offset ?
            """,
            (rs, rowNum) -> new TeamPointTransactionResponse(
                rs.getLong("id"),
                rs.getLong("tenant_id"),
                rs.getLong("user_id"),
                responseType(rs.getString("entry_type"), rs.getString("idempotency_key")),
                responseAmount(rs.getString("entry_type"), rs.getBigDecimal("amount")),
                rs.getBigDecimal("available_balance_after").intValue(),
                rs.getString("business_type"),
                rs.getObject("business_id", Long.class),
                usageDescription(rs),
                toLocalDateTime(rs.getTimestamp("created_at"))
            ),
            parameters.toArray()
        );
        return new TeamPointTransactionPageResponse(records, total == null ? 0 : total, safeCurrent, safePageSize);
    }

    boolean teamAccess(TenantContext c) {
        return "OWNER".equals(c.memberType()) || jdbcTemplate.queryForObject("""
            select count(*) from member_role mr join `role` r on r.id=mr.role_id
             where mr.member_id=? and r.tenant_id=? and r.code='ADMIN' and r.role_type='SYSTEM'
               and r.status='ACTIVE' and r.deleted_at is null
            """,Long.class,c.memberId(),c.tenantId())>0;
    }

    public record Totals(String label, Long id, long count, BigDecimal spent, BigDecimal frozen, long pending, long review) {}
    public record Detail(long execution, Long task, String member, String project, String scene, String model,
                         String status, BigDecimal spent, BigDecimal frozen, LocalDateTime created, String issue, LocalDateTime frozenSince) {}
    public record Report(boolean team, Totals totals, List<Totals> groups, List<Detail> rows, long total) {}
    private static final String SPENT = "(r.settled_points-r.refunded_points)";
    private static final String FROZEN = "greatest(0,r.reserved_points-r.settled_points-r.released_points)";
    private static final String SUMS = "count(*),coalesce(sum("+SPENT+"),0),coalesce(sum("+FROZEN+"),0),"
        +"count(case when r.status='RESERVED' then 1 end),count(case when r.status='SETTLEMENT_REVIEW_REQUIRED' then 1 end)";
    static final String ISSUE = """
            case when r.status='SETTLEMENT_REVIEW_REQUIRED' then
              (select max(case when l.error_message like '%OutputAudioSensitiveContentDetected%' then '音频审核失败'
                when l.error_message like '%OutputVideoSensitiveContentDetected%' then '视频审核失败'
                when l.error_message like '%No available compatible accounts%' then '无可用账号'
                when l.error_message like '%HTTP 503%' then '供应商不可用'
                when l.error_message like '%HTTP 400%' then '请求异常' end)
               from ai_call_log l where l.tenant_id=r.tenant_id and l.execution_id=e.id) end
            """;
    private static final String SOURCES = """
         from ai_point_reservation r join ai_execution_task e on e.id=r.execution_id and e.tenant_id=r.tenant_id
         left join project p on p.id=e.project_id and p.tenant_id=r.tenant_id
         left join app_user u on u.id=r.user_id
         left join ai_model m on m.id=coalesce(e.resolved_model_id,e.requested_model_id)
         left join script_analysis_task t on t.execution_id=e.id and t.tenant_id=r.tenant_id and t.id=e.business_id
            and e.business_type='SCRIPT_ANALYSIS_TASK'
        """;

    @Transactional(readOnly=true)
    public Report report(long tenant, LocalDate from, LocalDate to, boolean mine, String state, String dimension,
                         Long member, Long project, int page) {
        var viewer = tenantContextResolver.requireActiveMember(tenant);
        boolean team = teamAccess(viewer);
        String filter = " where r.tenant_id=? ";
        List<Object> params = new ArrayList<>(List.of(tenant));
        if (!team || mine) member=viewer.userId();
        if (member!=null) { filter+=" and r.user_id=?"; params.add(member); }
        if (project!=null) { filter+=" and e.project_id=?"; params.add(project); }
        if (from!=null) { filter+=" and e.created_at>=?"; params.add(from.atStartOfDay()); }
        if (to!=null) { filter+=" and e.created_at<?"; params.add(to.plusDays(1).atStartOfDay()); }
        if (from!=null && to!=null && to.isBefore(from)) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"日期范围无效");
        String group=switch(dimension) {
            case "member" -> "u.nickname,r.user_id";
            case "project" -> "p.name,e.project_id";
            case "model" -> "m.name,m.id";
            case "scene" -> "r.scene,null";
            case "episode" -> "concat(p.name,' · 第',coalesce(s.episode_no,b.episode_no),'集'),e.project_id";
            case "shot" -> "concat(p.name,' · 第',s.episode_no,'集 · 分镜 #',s.id),s.id";
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR,"统计维度无效");
        };
        String source=SOURCES;
        if (dimension.equals("episode") || dimension.equals("shot")) source+="""
             left join storyboard_batch_item b on b.execution_id=e.id and b.tenant_id=r.tenant_id
             left join ai_video_task v on v.id=e.business_id and e.business_type='AI_VIDEO_TASK' and v.tenant_id=r.tenant_id
             left join ai_image_task i on i.id=e.business_id and e.business_type='AI_IMAGE_TASK' and i.target_type='STORYBOARD' and i.tenant_id=r.tenant_id
             left join storyboard s on s.id=coalesce(v.storyboard_id,i.target_id) and s.tenant_id=r.tenant_id and s.project_id=e.project_id
            """;
        var totals=jdbcTemplate.queryForObject("select null,null,"+SUMS+SOURCES+filter,(rs,n)->totals(rs,null),params.toArray());
        if ("FROZEN".equals(state)) {
            filter+=" and r.status in ('RESERVED','SETTLEMENT_REVIEW_REQUIRED')";
        } else if (!"ALL".equals(state)) {
            filter+=" and r.status=?";
            params.add(state);
        }
        var groups=jdbcTemplate.query("select "+group+","+SUMS+source+filter+" group by 1,2 order by 4 desc,5 desc,1,2",
            (rs,n)->totals(rs,dimension),params.toArray());
        long count=groups.stream().mapToLong(Totals::count).sum();
        params.add(20L*Math.max(0L,(long)page-1));
        var rows=jdbcTemplate.query("select e.id,t.id,u.nickname,p.name,r.scene,r.business_type,m.name,r.status,"
            +SPENT+","+FROZEN+",e.created_at,e.status,r.created_at,"+ISSUE+SOURCES+filter+" order by e.created_at desc,r.id desc limit 20 offset ?",
            (rs,n)->new Detail(rs.getLong(1),rs.getObject(2,Long.class),rs.getString(3),rs.getString(4),
                usageScene(rs.getString(5),rs.getString(6)),rs.getString(7),rs.getString(8),rs.getBigDecimal(9),
                rs.getBigDecimal(10),rs.getTimestamp(11).toLocalDateTime(),issue(rs.getString(14),rs.getString(12)),rs.getTimestamp(13).toLocalDateTime()),params.toArray());
        return new Report(team,totals,groups,rows,count);
    }

    static String issue(String error,String status) {
        return error!=null?error:switch(status) {
            case "CANCELED" -> "任务已取消"; case "TIMED_OUT" -> "查询超时"; case "SUCCEEDED" -> "已完成待核账";
            case "FAILED" -> "失败待核账"; default -> "处理中";
        };
    }

    public record Review(long id, LocalDateTime time, boolean automatic, String outcome,
                         long execution, long task, String member, String project, String scene, boolean script) {}
    public record Reviews(List<Review> rows, long total) {}

    @Transactional(readOnly=true)
    public Reviews reviews(long tenant, String source, int page) {
        if (!teamAccess(tenantContextResolver.requireActiveMember(tenant))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅团队管理员或所有者可查看复核记录。");
        }
        // Only the task detail endpoint may disclose operator identity and review notes.
        String from = """
             from script_settlement_review_action a
             join ai_point_reservation r on r.id=a.reservation_id and r.tenant_id=a.tenant_id
             left join app_user u on u.id=r.user_id
             left join ai_execution_task e on e.id=r.execution_id and e.tenant_id=r.tenant_id
             left join project p on p.id=e.project_id and p.tenant_id=r.tenant_id
             where a.tenant_id=?
            """ + switch (source) {
                case "ALL" -> "";
                case "AUTO" -> " and a.actor_id is null";
                case "MANUAL" -> " and a.actor_id is not null";
                default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "复核方式无效");
            };
        long total = jdbcTemplate.queryForObject("select count(*)"+from, Long.class, tenant);
        var rows = jdbcTemplate.query("""
            select a.id,a.created_at,a.actor_id is null,a.outcome,r.execution_id,r.business_id,u.nickname,p.name,r.scene,r.business_type
            """+from+" order by a.id desc limit 20 offset ?",
            (rs,n) -> new Review(rs.getLong(1),rs.getTimestamp(2).toLocalDateTime(),rs.getBoolean(3),
                rs.getString(4),rs.getLong(5),rs.getLong(6),rs.getString(7),rs.getString(8),
                usageScene(rs.getString(9),rs.getString(10)),"SCRIPT_ANALYSIS_TASK".equals(rs.getString(10))),
            tenant,20L*Math.max(0L,(long)page-1));
        return new Reviews(rows,total);
    }

    private Totals totals(ResultSet rs,String dimension) throws SQLException {
        String label=rs.getString(1);
        if ("scene".equals(dimension)) label=usageScene(label,null);
        return new Totals(label,rs.getObject(2,Long.class),rs.getLong(3),rs.getBigDecimal(4),rs.getBigDecimal(5),rs.getLong(6),rs.getLong(7));
    }

    private String usageDescription(ResultSet rs) throws SQLException {
        String existing = rs.getString("description");
        if (existing != null && !existing.isBlank() && !"-".equals(existing.trim())) return existing;
        String entryType = rs.getString("entry_type");
        if ("GRANT".equals(entryType)) return "积分发放";

        StringJoiner description = new StringJoiner(" · ");
        String projectName = rs.getString("project_name");
        if (projectName != null && !projectName.isBlank()) description.add("《" + projectName + "》");
        description.add(usageScene(rs.getString("usage_scene"), rs.getString("usage_business_type")));
        Long executionId = rs.getObject("usage_execution_id", Long.class);
        Long businessId = rs.getObject("usage_business_id", Long.class);
        if (executionId != null) description.add("任务 #" + executionId);
        else if (businessId != null) description.add("业务任务 #" + businessId);
        description.add(switch (entryType) {
            case "RESERVE" -> "积分预扣，任务完成后按实际用量结算";
            case "INCREMENTAL_RESERVE" -> "追加预扣，供后续生成或模型调用使用";
            case "SETTLE" -> "实际消耗（从预扣积分结算）";
            case "RELEASE" -> "释放未使用的预扣积分，返还可用余额";
            case "REFUND" -> "退回已消耗的积分";
            case "SETTLEMENT_REVIEW" -> "用量待核对，尚未完成最终结算";
            default -> "积分变动";
        });
        return description.toString();
    }

    static String usageScene(String scene, String businessType) {
        for (AiBusinessScene value : AiBusinessScene.values()) {
            if (value.code().equals(scene)) return value.displayName();
        }
        if (scene != null) {
            String label = switch (scene) {
                case "script_analysis" -> "剧本分析";
                case "ai_image_generate" -> "图片生成";
                case "ai_video_generate" -> "视频生成";
                case "free_creation_video" -> "自由创作视频";
                case "free_creation_image" -> "自由创作图片";
                case "video_decomposition_video_analysis" -> "视频拆剧：视频理解";
                case "video_decomposition_draft_generation" -> "视频拆剧：剧本草稿生成";
                default -> null;
            };
            if (label != null) return label;
        }
        return switch (businessType == null ? "" : businessType) {
            case "AI_IMAGE", "AI_IMAGE_TASK" -> "图片生成";
            case "AI_VIDEO", "AI_VIDEO_TASK" -> "视频生成";
            case "SCRIPT_AI_OPERATION" -> "剧本AI处理";
            case "SCRIPT_ANALYSIS_TASK" -> "剧本分析";
            case "REVIEW_TASK" -> "剧本审核";
            case "VIDEO_DECOMPOSITION_EPISODE" -> "视频拆剧";
            default -> "AI任务";
        };
    }

    private TeamPointAccountResponse readAccount(Long tenantId) {
        return jdbcTemplate.queryForObject("""
            select tenant_id, balance, trial_balance, total_granted, total_consumed, updated_at
              from team_point_account
             where tenant_id = ?
            """,
            (rs, rowNum) -> new TeamPointAccountResponse(
                rs.getLong("tenant_id"),
                rs.getInt("balance"),
                rs.getBigDecimal("trial_balance"),
                rs.getInt("total_granted"),
                rs.getInt("total_consumed"),
                toLocalDateTime(rs.getTimestamp("updated_at"))
            ),
            tenantId
        );
    }

    private LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }

    private String responseType(String entryType, String idempotencyKey) {
        if (!"GRANT".equals(entryType)) return entryType;
        if (idempotencyKey != null
            && (idempotencyKey.startsWith("order:") || idempotencyKey.startsWith("subscription:"))) {
            return "ENTITLEMENT_GRANT";
        }
        return "ADJUST_GRANT";
    }

    private int responseAmount(String entryType, BigDecimal amount) {
        return ("RESERVE".equals(entryType)
            || "INCREMENTAL_RESERVE".equals(entryType)
            || "SETTLE".equals(entryType)
            ? amount.negate()
            : amount).intValue();
    }
}

package com.antshorttv.productiontask;

import com.antshorttv.rbac.MenuAuthorization;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.RbacPermissionService;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ProductionTaskService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.freecreation.FreeCreationService freeCreations;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.freecreation.FreeCreationMediaService freeCreationMedia;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.AsyncImageStorageRecoveryService storageRecovery;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.VideoQueryRecoveryService queryRecovery;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.execution.AiExecutionService executions;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.querycache.QueryResultCache queryCache = com.antshorttv.querycache.QueryResultCache.disabled();
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.script.ScriptSettlementReviewService settlementReviews;
    private static final Map<String,String> OPERATION_PERMISSIONS=Map.ofEntries(
        Map.entry("STORYBOARD_PROMPT_OPTIMIZE","PROMPT:AI_GENERATE"),
        Map.entry("SCRIPT_GENERATE","SCRIPT:AI_GENERATE"), Map.entry("SCRIPT_REWRITE","SCRIPT:AI_REWRITE"),
        Map.entry("ASSET_NORMALIZATION","ELEMENT:AI_EXTRACT"), Map.entry("ELEMENT_EXTRACT","ELEMENT:AI_EXTRACT"),
        Map.entry("SCOPED_ASSET_REEXTRACTION","ELEMENT:AI_EXTRACT"), Map.entry("STORYBOARD_BREAKDOWN","STORYBOARD:AI_BREAKDOWN"),
        Map.entry("PROMPT_GENERATE","PROMPT:AI_GENERATE"), Map.entry("SCRIPT_EPISODE_SPLIT","SCRIPT:EDIT"),
        Map.entry("SCRIPT_EPISODE_SUMMARY","SCRIPT:EDIT"), Map.entry("SCRIPT_EPISODE_ASSETS","SCRIPT:EDIT"),
        Map.entry("CHARACTER_PROMPT_SIMILARITY","ELEMENT:AI_EXTRACT"));
    private static final Map<String,String> OPERATION_NAMES=Map.ofEntries(
        Map.entry("STORYBOARD_PROMPT_OPTIMIZE","分镜提示词优化"),
        Map.entry("ASSET_NORMALIZATION","资产自动归一"), Map.entry("SCRIPT_GENERATE","剧本生成"),
        Map.entry("SCRIPT_REWRITE","剧本改写"), Map.entry("ELEMENT_EXTRACT","资产提取"),
        Map.entry("SCOPED_ASSET_REEXTRACTION","范围资产重提取"), Map.entry("STORYBOARD_BREAKDOWN","分镜生成"),
        Map.entry("PROMPT_GENERATE","提示词生成"), Map.entry("SCRIPT_EPISODE_SPLIT","剧集拆分"),
        Map.entry("SCRIPT_EPISODE_SUMMARY","剧集概要"), Map.entry("SCRIPT_EPISODE_ASSETS","剧集资产识别"),
        Map.entry("CHARACTER_PROMPT_SIMILARITY","角色形态相似度检查"));
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate sql;
    private final TenantContextResolver tenants;
    private final RbacPermissionService permissions;
    private final ObjectMapper mapper;
    private final ProductionTaskReferenceReader referenceReader;
    public ProductionTaskService(JdbcTemplate jdbc, TenantContextResolver tenants, RbacPermissionService permissions,ObjectMapper mapper) {
        this.jdbc=jdbc; this.sql=new NamedParameterJdbcTemplate(jdbc); this.tenants=tenants; this.permissions=permissions;this.mapper=mapper;
        this.referenceReader=new ProductionTaskReferenceReader(jdbc,mapper);
    }

    public record Page(List<Map<String,Object>> items, long total, int page, int pageSize, boolean canViewTeamTasks) {}
    public record Summary(long total, Map<String,Long> counts) {}
    record Access(TenantContext context, boolean team, Set<String> permissions) {}
    record Predicate(String text, Map<String,Object> params) {}
    record TextChunk(String text, boolean hasMore) {}

    Access access(long tenantId) {
        TenantContext c=tenants.requireActiveMember(tenantId);
        if (c.isPlatformReader()) return new Access(c,true,permissions.permissionCodes(c));
        boolean team="OWNER".equals(c.memberType()) || jdbc.queryForObject("""
            select count(*) from member_role mr join `role` r on r.id=mr.role_id
            where mr.member_id=? and r.tenant_id=? and r.code='ADMIN' and r.role_type='SYSTEM'
              and r.status='ACTIVE' and r.deleted_at is null
            """,Long.class,c.memberId(),tenantId)>0;
        Set<String> menus = permissions.permissionCodes(c);
        if (!menus.contains("MENU:PRODUCTION_TASKS") && !menus.contains("MENU:FREE_CREATION")) throw denied();
        return new Access(c,team,menus);
    }

    private static final String CANVAS_VISIBILITY = """
        and (t.type <> 'FREE_CREATION' or t.created_by=:user or not exists
            (select 1 from free_creation fc where fc.id=t.id and fc.tenant_id=t.tenant_id and fc.canvas_private=true))
        """;

    private Predicate predicate(Access a,ProductionTaskQuery q) {
        Map<String,Object> p=new HashMap<>(); p.put("tenant",a.context.tenantId());
        StringBuilder where=new StringBuilder(" t.tenant_id=:tenant");
        if (q.effectiveScope().equals("team")) {
            if(!a.team) throw denied();
            where.append(" ").append(CANVAS_VISIBILITY);
            p.put("user",a.context.userId());
        }
        else {
            if(q.creatorId()!=null && !q.creatorId().equals(a.context.userId())) throw denied();
            where.append(" and t.created_by=:user"); p.put("user",a.context.userId());
        }
        if(q.type()!=null && !q.type().isBlank()) {
            if(!ProductionTaskSources.TYPES.contains(q.type())) throw invalid();
            where.append(" and t.type=:type");p.put("type",q.type());
        }
        if ("SCRIPT_SETTLEMENT_REVIEW".equals(q.statusGroup())) {
            where.append("""
                 and t.type='SCRIPT_ANALYSIS' and exists (
                   select 1 from ai_point_reservation r where r.tenant_id=t.tenant_id and r.execution_id=t.execution_id
                     and r.status='SETTLEMENT_REVIEW_REQUIRED')
                """);
        } else if(q.statusGroup()!=null && !q.statusGroup().isBlank()) {
            if(!List.of("QUEUED","RUNNING","WAITING_USER","SUCCEEDED","PARTIAL","FAILED","CANCELED").contains(q.statusGroup())) throw invalid();
            where.append(" and t.status_group=:state");p.put("state",q.statusGroup());
        }
        if(q.projectId()!=null) {where.append(" and t.project_id=:project");p.put("project",q.projectId());}
        if(q.creatorId()!=null) {where.append(" and t.created_by=:creator");p.put("creator",q.creatorId());}
        if(q.createdFrom()!=null) {where.append(" and t.created_at>=:since");p.put("since",q.createdFrom());}
        if(q.createdTo()!=null) {where.append(" and t.created_at<=:until");p.put("until",q.createdTo());}
        if(q.createdFrom()!=null && q.createdTo()!=null && q.createdFrom().isAfter(q.createdTo())) throw invalid();
        return new Predicate(where.toString(),p);
    }

    public Page list(long tenantId,ProductionTaskQuery query) {
        Access a=access(tenantId); Predicate p=predicate(a,query);
        return page(a,query,p.text+" and t.parent_id is null and t.root_visible=true",p.params);
    }

    private Page page(Access a,ProductionTaskQuery q,String where,Map<String,Object> params) {
        String from=" from ("+ProductionTaskSources.ALL+") t where "+where;
        long total=sql.queryForObject("select count(*)"+from,params,Long.class);
        params.put("limit",q.effectiveSize());params.put("offset",(long)(q.effectivePage()-1)*q.effectiveSize());
        List<Map<String,Object>> rows=sql.queryForList("select t.*"+from
            +" order by case when t.status_group in ('RUNNING','QUEUED') then 0 else 1 end, t.created_at desc,t.type,t.id desc limit :limit offset :offset",params);
        return new Page(present(a,rows),total,q.effectivePage(),q.effectiveSize(),a.team);
    }

    public Summary summary(long tenantId,ProductionTaskQuery query) {
        Access a=access(tenantId);Predicate p=predicate(a,query);
        return queryCache.read(com.antshorttv.querycache.QueryResultCache.Region.TASKS,
            com.antshorttv.querycache.QueryResultCache.Scope.tenant(tenantId),Arrays.asList(tenantId,a.context.userId(),p.text,p.params),Summary.class,()->loadSummary(p));
    }

    private Summary loadSummary(Predicate p) {
        Map<String,Long> counts=new LinkedHashMap<>();
        for(String status:List.of("QUEUED","RUNNING","WAITING_USER","SUCCEEDED","PARTIAL","FAILED","CANCELED")) counts.put(status,0L);
        sql.query("select t.status_group,count(*) amount from ("+ProductionTaskSources.ALL+") t where "+p.text
            +" and t.parent_id is null and t.root_visible=true group by t.status_group",p.params,rs->{counts.put(rs.getString(1),rs.getLong(2));});
        return new Summary(counts.values().stream().mapToLong(Long::longValue).sum(),counts);
    }

    Map<String,Object> requireRow(Access a,String key) {
        String[] parts=key.split(":",-1);
        if(parts.length!=2 || !ProductionTaskSources.TYPES.contains(parts[0]) || !parts[1].matches("[1-9][0-9]{0,17}")) throw invalid();
        List<Map<String,Object>> rows=sql.queryForList("select t.* from ("+ProductionTaskSources.ALL+") t where t.tenant_id=:tenant and t.type=:type and t.id=:id "+CANVAS_VISIBILITY,
            Map.of("tenant",a.context.tenantId(),"type",parts[0],"id",Long.parseLong(parts[1]),"user",a.context.userId()));
        if(rows.size()!=1) throw denied();
        Map<String,Object> row=rows.get(0);
        // Free creations are shared with all active team members in their business page too.
        if(!a.team && !"FREE_CREATION".equals(row.get("type")) && !Objects.equals(number(row,"created_by"),a.context.userId())) throw denied();
        return row;
    }

    public Map<String,Object> detail(long tenantId,String key) {
        Access a=access(tenantId);var row=requireRow(a,key);
        var result=present(a,List.of(row)).get(0);
        if (a.context.isPlatformReader()) return result;
        if("FREE_CREATION".equals(row.get("type")) && !Boolean.TRUE.equals(result.get("restricted"))
            && Objects.equals(number(row,"created_by"),a.context.userId()) && number(row,"execution_id")!=null && freeCreations!=null) {
            @SuppressWarnings("unchecked") var actions=(List<String>)result.get("allowedActions");
            if((actions.contains("RETRY")||actions.contains("REGENERATE"))
                && freeCreations.videoSubmissionUnderReview(tenantId,number(row,"execution_id"))) {
                actions.remove("RETRY");actions.remove("REGENERATE");
            }
        }
        if(!Boolean.TRUE.equals(result.get("restricted")) && Objects.equals(number(row,"created_by"),a.context.userId())
            && Set.of("IMAGE","FREE_CREATION").contains(String.valueOf(row.get("type")))
            && number(row,"execution_id")!=null && storageRecovery!=null
            && storageRecovery.canResume(executions.requireTask(number(row,"execution_id")))) {
            @SuppressWarnings("unchecked") var actions=(List<String>)result.get("allowedActions");
            actions.add("RESUME_STORAGE");
        }
        if(!Boolean.TRUE.equals(result.get("restricted")) && Objects.equals(number(row,"created_by"),a.context.userId())
            && Set.of("VIDEO","FREE_CREATION").contains(String.valueOf(row.get("type")))
            && number(row,"execution_id")!=null && queryRecovery!=null
            && queryRecovery.canResume(executions.requireTask(number(row,"execution_id")))) {
            @SuppressWarnings("unchecked") var actions=(List<String>)result.get("allowedActions");
            actions.add("RESUME_VIDEO_QUERY");
        }
        if (settlementReviews != null && "SCRIPT_ANALYSIS".equals(row.get("type"))
            && !Boolean.TRUE.equals(result.get("restricted")) && canReadContent(a,row) && number(row,"execution_id")!=null) {
            long execution = number(row,"execution_id");
            result.put("scriptRecovery", Map.of("executionId", execution, "settlement", settlementReviews.describe(tenantId,execution)));
        }
        return result;
    }

    public Map<String,Object> reviewScriptSettlement(long tenant, String key, long execution, long version, String note, String action) {
        var access = access(tenant);
        var row = requireRow(access,key);
        if (access.context.isPlatformReader() || !"SCRIPT_ANALYSIS".equals(row.get("type"))
            || !Objects.equals(number(row,"execution_id"),execution) || !canReadContent(access,row)
            || Boolean.TRUE.equals(present(access,List.of(row)).get(0).get("restricted"))) throw denied();
        settlementReviews.review(tenant,number(row,"id"),execution,version,note,action);
        return detail(tenant,key);
    }

    /** Bounded, task-scoped read model. It never calls production services or writes state. */
    public Map<String,Object> content(long tenantId,String key) {
        Access a=access(tenantId); Map<String,Object> row=requireRow(a,key);
        Map<String,Object> summary=present(a,List.of(row)).get(0);
        List<Map<String,Object>> sections;
        if(Boolean.TRUE.equals(summary.get("restricted")) || !canReadContent(a,row)) {
            sections=List.of(section("submission","本次提交","FIELDS","RESTRICTED",null,List.of(),List.of(),false));
        } else {
            sections=sections(a,row);
        }
        String revision=contentRevision(a.context.tenantId(),row);
        sections.forEach(section->section.put("sourceVersion",key+"@"+revision));
        return Map.of("schemaVersion",1,"taskKey",key,"contentRevision",revision,"sections",sections);
    }

    /** Reads an allowlisted text section in bounded chunks; it never accepts storage or SQL identifiers. */
    public Map<String,Object> contentSection(long tenantId,String key,String sectionKey,int offset,int page,int pageSize) {
        Access a=access(tenantId); Map<String,Object> row=requireRow(a,key);
        Map<String,Object> summary=present(a,List.of(row)).get(0);
        if(Boolean.TRUE.equals(summary.get("restricted")) || !canReadContent(a,row)) throw denied();
        Map<String,Object> collection=collectionSection(a.context.tenantId(),key,row,sectionKey,page,pageSize);
        if(collection!=null) return collection;
        if(offset<0 || offset==Integer.MAX_VALUE) throw invalid();
        TextChunk chunk=sectionText(a.context.tenantId(),row,sectionKey,offset);
        if(chunk==null) throw invalid();
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("taskKey",key); result.put("sectionKey",sectionKey); result.put("availability",available(chunk.text()));
        result.put("text",chunk.text()); result.put("hasMore",chunk.hasMore());
        if(chunk.hasMore()) result.put("nextOffset",offset+chunk.text().length());
        return result;
    }

    private Map<String,Object> collectionSection(long tenant,String key,Map<String,Object> row,String sectionKey,int page,int pageSize) {
        String type=String.valueOf(row.get("type"));
        if(page<1 || pageSize<1) throw invalid();
        int size=Math.min(pageSize,100); long offset=(long)(page-1)*size;
        if(type.equals("FREE_CREATION") && (sectionKey.equals("results") || sectionKey.startsWith("references-"))) {
            var context=freeCreations.authorize(tenant);
            String role=sectionKey.equals("results")?"OUTPUT":"REFERENCE";
            String kind=sectionKey.equals("results")?String.valueOf(row.get("subtype")):sectionKey.substring("references-".length());
            if(!Set.of("IMAGE","VIDEO","AUDIO").contains(kind)) throw invalid();
            var items=freeCreationItems(context,row,role,kind);
            int from=(int)Math.min(offset,items.size()),to=Math.min(from+size,items.size());
            return collection(key,sectionKey,items.subList(from,to),page,size,items.isEmpty()?"PENDING":"AVAILABLE",to<items.size());
        }
        if(type.equals("VIDEO_DECOMPOSITION") && sectionKey.equals("submission")) {
            return collection(key,sectionKey,sql.queryForList("select episode_no,source_file_name,mime_type,file_size,duration_seconds,status from video_decomposition_episode where tenant_id=:tenant and batch_id=:batch order by episode_no,id limit :limit offset :offset",
                Map.of("tenant",tenant,"batch",number(row,"id"),"limit",size+1,"offset",offset)),page,size,"AVAILABLE");
        }
        if(type.equals("STORYBOARD_BATCH") && sectionKey.equals("submission")) {
            return collection(key,sectionKey,sql.queryForList("select episode_no,episode_id,execution_id from storyboard_batch_item where tenant_id=:tenant and batch_id=:batch order by episode_no,id limit :limit offset :offset",
                Map.of("tenant",tenant,"batch",number(row,"id"),"limit",size+1,"offset",offset)),page,size,"AVAILABLE");
        }
        if(!sectionKey.equals("results") || !List.of("IMAGE","VIDEO").contains(type)) return null;
        String table=type.equals("IMAGE")?"ai_image_result":"ai_video_result";
        String url=type.equals("IMAGE")?"image_url":"video_url";
        String thumbnail=type.equals("IMAGE")?"thumbnail_url":"cover_url";
        List<Map<String,Object>> rows=sql.queryForList("select id,"+url+" content_url,"+thumbnail+" thumbnail_url,width,height,is_selected,status from "+table+" where tenant_id=:tenant and task_id=:task order by id limit :limit offset :offset",
            Map.of("tenant",tenant,"task",resultTaskId(row),"limit",size+1,"offset",offset));
        return collection(key,sectionKey,media(rows.size()>size?rows.subList(0,size):rows,"content_url",
            number(row,"project_id"),type),page,size,
            rows.isEmpty()&&page==1?"PENDING":"AVAILABLE",rows.size()>size);
    }

    private Map<String,Object> collection(String key,String sectionKey,List<Map<String,Object>> rows,int page,int pageSize,String availability) {
        return collection(key,sectionKey,rows.size()>pageSize?rows.subList(0,pageSize):rows,page,pageSize,availability,rows.size()>pageSize);
    }

    private Map<String,Object> collection(String key,String sectionKey,List<Map<String,Object>> items,int page,int pageSize,String availability,boolean hasMore) {
        Map<String,Object> result=new LinkedHashMap<>(); result.put("taskKey",key);result.put("sectionKey",sectionKey);
        result.put("availability",availability);result.put("items",items);result.put("page",page);result.put("pageSize",pageSize);result.put("hasMore",hasMore);
        if(hasMore) result.put("nextPage",page+1);
        return result;
    }

    private TextChunk sectionText(long tenant,Map<String,Object> row,String sectionKey,int offset) {
        long id=Objects.requireNonNull(number(row,"id"));
        int start=offset+1;
        return switch(String.valueOf(row.get("type"))) {
            case "FREE_CREATION" -> sectionKey.equals("submission") ? textChunk("select substring(prompt,?,32001) body,char_length(prompt) total_length from free_creation where tenant_id=? and id=?",offset,start,tenant,id) : null;
            case "IMAGE" -> sectionKey.equals("submission") ? textChunk("select substring(prompt,?,32001) body,char_length(prompt) total_length from ai_image_task where tenant_id=? and id=?",offset,start,tenant,id) : null;
            case "VIDEO" -> sectionKey.equals("submission") ? textChunk("select substring(prompt,?,32001) body,char_length(prompt) total_length from ai_video_task where tenant_id=? and id=?",offset,start,tenant,id) : null;
            case "SCRIPT_ANALYSIS" -> sectionKey.equals("submission") ? textChunk("select substring(v.content,?,32001) body,char_length(v.content) total_length from script_analysis_task t join script_version v on v.id=t.script_version_id and v.tenant_id=t.tenant_id where t.tenant_id=? and t.id=?",offset,start,tenant,id) : null;
            case "REVIEW" -> switch(sectionKey) {
                case "submission" -> textChunk("select substring(v.content,?,32001) body,char_length(v.content) total_length from review_task t join review_script_version v on v.id=t.script_version_id and v.tenant_id=t.tenant_id where t.tenant_id=? and t.id=?",offset,start,tenant,id);
                case "results" -> textChunk("select substring(report_markdown,?,32001) body,char_length(report_markdown) total_length from review_task where tenant_id=? and id=?",offset,start,tenant,id);
                default -> null;
            };
            case "VIDEO_EPISODE" -> sectionKey.equals("results") ? textChunk("select substring(coalesce(r.content,e.draft_content),?,32001) body,char_length(coalesce(r.content,e.draft_content)) total_length from video_decomposition_episode e left join video_decomposition_script_result r on r.episode_id=e.id and r.tenant_id=e.tenant_id where e.tenant_id=? and e.id=?",offset,start,tenant,id) : null;
            case "SCRIPT_OPERATION" -> switch(sectionKey) {
                case "submission" -> textChunk("select substring(v.content,?,32001) body,char_length(v.content) total_length from script_ai_operation t join script_version v on v.id=t.script_version_id and v.tenant_id=t.tenant_id where t.tenant_id=? and t.id=?",offset,start,tenant,id);
                case "results" -> textChunk("select substring(v.content,?,32001) body,char_length(v.content) total_length from script_ai_operation t join script_version v on t.result_type='SCRIPT_VERSION' and v.id=t.result_id and v.tenant_id=t.tenant_id where t.tenant_id=? and t.id=?",offset,start,tenant,id);
                default -> null;
            };
            default -> null;
        };
    }

    private TextChunk textChunk(String query,int offset,Object... args) {
        Map<String,Object> row=one(query,args);
        if(row.isEmpty()) return new TextChunk("",false);
        long total=number(row,"total_length")==null?0:number(row,"total_length");
        if(offset>total) throw invalid();
        String candidate=text(row.get("body"));
        boolean hasMore=candidate.length()>32000;
        return new TextChunk(hasMore?candidate.substring(0,32000):candidate,hasMore);
    }

    private String scriptVersionContent(long tenant,String table,long id) {
        Map<String,Object> task=one("select script_version_id from "+table+" where tenant_id=? and id=?",tenant,id);
        return text(one("select content from script_version where tenant_id=? and id=?",tenant,number(task,"script_version_id")).get("content"));
    }
    private String reviewVersionContent(long tenant,long id) {
        Map<String,Object> task=one("select script_version_id from review_task where tenant_id=? and id=?",tenant,id);
        return text(one("select content from review_script_version where tenant_id=? and id=?",tenant,number(task,"script_version_id")).get("content"));
    }
    private String episodeResultContent(long tenant,long id) {
        String result=text(one("select content from video_decomposition_script_result where tenant_id=? and episode_id=?",tenant,id).get("content"));
        return first(result,text(one("select draft_content from video_decomposition_episode where tenant_id=? and id=?",tenant,id).get("draft_content")));
    }
    private String operationResultContent(long tenant,long id) {
        Map<String,Object> task=one("select result_type,result_id from script_ai_operation where tenant_id=? and id=?",tenant,id);
        return "SCRIPT_VERSION".equals(task.get("result_type")) ? text(one("select content from script_version where tenant_id=? and id=?",tenant,number(task,"result_id")).get("content")) : "";
    }

    private boolean canReadContent(Access a,Map<String,Object> row) {
        if("FREE_CREATION".equals(row.get("type"))) return true;
        Long project=number(row,"project_id");
        if(project==null) return Objects.equals(number(row,"created_by"),a.context.userId());
        Set<String> codes=projectPermissions(a,project);
        String type=String.valueOf(row.get("type"));
        if(type.equals("VIRTUAL_AVATAR")) return MenuAuthorization.allows(codes, "ELEMENT:VIEW");
        if(type.equals("IMAGE")) return MenuAuthorization.allows(codes, "AI_IMAGE_TASK:VIEW");
        if(List.of("VIDEO","SUBTITLE_ERASE","VIDEO_ENHANCE").contains(type)) return MenuAuthorization.allows(codes, "AI_VIDEO_TASK:VIEW");
        if(type.equals("SCRIPT_ANALYSIS")) return MenuAuthorization.allows(codes, "SCRIPT:VIEW");
        if(type.equals("STORYBOARD_BATCH") || type.equals("STORYBOARD_ITEM")) return MenuAuthorization.allows(codes, "STORYBOARD:VIEW");
        if(type.equals("SCRIPT_OPERATION")) {
            String subtype=String.valueOf(row.get("subtype"));
            if(!MenuAuthorization.allows(codes, scriptOperationContentPermission(subtype))) return false;
            if(List.of("ELEMENT_EXTRACT","SCOPED_ASSET_REEXTRACTION","ASSET_NORMALIZATION").contains(subtype)) return MenuAuthorization.allows(codes, "ELEMENT:VIEW");
            if("STORYBOARD_BREAKDOWN".equals(subtype)) return MenuAuthorization.allows(codes, "STORYBOARD:VIEW");
            return true;
        }
        return MenuAuthorization.allows(codes, "PROJECT:VIEW");
    }

    static String scriptOperationContentPermission(String operation) {
        return OPERATION_NAMES.containsKey(operation) ? "SCRIPT:VIEW" : "UNSUPPORTED";
    }

    private String contentRevision(long tenant, Map<String,Object> row) {
        if("FREE_CREATION".equals(row.get("type"))) {
            var revision=one("select e.updated_at revision from free_creation f join ai_execution_task e on e.id=f.execution_id where f.tenant_id=? and f.id=?",tenant,number(row,"id"));
            return text(revision.get("revision"));
        }
        if(List.of("VIDEO_ENHANCE","SUBTITLE_ERASE").contains(row.get("type"))) {
            var postTable="VIDEO_ENHANCE".equals(row.get("type"))?"video_enhance_task":"subtitle_erase_task";
            return text(one("select e.updated_at revision from "+postTable+" t join ai_execution_task e on e.id=t.execution_id where t.tenant_id=? and t.id=?",
                tenant,number(row,"id")).get("revision"));
        }
        String table=switch(String.valueOf(row.get("type"))) {
            case "VIRTUAL_AVATAR" -> "virtual_avatar_task";
            case "IMAGE" -> "ai_image_task";
            case "VIDEO" -> "ai_video_task";
            case "SCRIPT_ANALYSIS" -> "script_analysis_task";
            case "SCRIPT_OPERATION" -> "script_ai_operation";
            case "REVIEW" -> "review_task";
            case "VIDEO_DECOMPOSITION" -> "video_decomposition_batch";
            case "VIDEO_EPISODE" -> "video_decomposition_episode";
            case "STORYBOARD_BATCH" -> "storyboard_batch";
            case "STORYBOARD_ITEM" -> "storyboard_batch_item";
            default -> null;
        };
        if(table==null) return "unknown";
        String column=table.startsWith("storyboard_batch") ? "created_at" : "updated_at";
        Map<String,Object> revision=one("select "+column+" revision from "+table+" where tenant_id=? and id=?",tenant,resultTaskId(row));
        return text(revision.get("revision"));
    }

    private Set<String> projectPermissions(Access a,long project) {
        if(permissions.canAccessTeamProjects(a.context)) return a.permissions;
        Set<String> codes=new HashSet<>();
        sql.query("""
            select p.code from project_member pm
            join project_role pr on pr.id=pm.role_id and pr.tenant_id=pm.tenant_id and pr.project_id=pm.project_id and pr.status='ACTIVE'
            join project_role_permission rp on rp.role_id=pr.id and rp.tenant_id=pr.tenant_id and rp.project_id=pr.project_id
            join permission p on p.id=rp.permission_id
            where pm.tenant_id=:tenant and pm.user_id=:user and pm.status='ACTIVE' and pm.project_id=:project
            """,Map.of("tenant",a.context.tenantId(),"user",a.context.userId(),"project",project),
            (org.springframework.jdbc.core.RowCallbackHandler) rs->codes.add(rs.getString(1)));
        return codes.contains("MENU:PROJECTS") ? a.permissions : Set.of();
    }

    private List<Map<String,Object>> sections(Access a,Map<String,Object> row) {
        long tenant=a.context.tenantId(), id=Objects.requireNonNull(number(row,"id"));
        return switch(String.valueOf(row.get("type"))) {
            case "FREE_CREATION" -> freeCreationSections(a.context,row);
            case "VIRTUAL_AVATAR" -> avatarSections(tenant,id);
            case "IMAGE" -> imageSections(tenant,id);
            case "VIDEO" -> videoSections(tenant,id,resultTaskId(row));
            case "SUBTITLE_ERASE", "VIDEO_ENHANCE" -> processedVideoSections(tenant,id,"VIDEO_ENHANCE".equals(row.get("type")));
            case "SCRIPT_ANALYSIS" -> analysisSections(tenant,id);
            case "REVIEW" -> reviewSections(tenant,id);
            case "VIDEO_DECOMPOSITION", "VIDEO_EPISODE" -> decompositionSections(tenant,id,String.valueOf(row.get("type")));
            case "STORYBOARD_BATCH", "STORYBOARD_ITEM" -> storyboardSections(tenant,id,String.valueOf(row.get("type")));
            case "SCRIPT_OPERATION" -> operationSections(tenant,id);
            default -> List.of(section("submission","本次提交","FIELDS","UNSUPPORTED",null,List.of(),List.of(),false));
        };
    }

    private List<Map<String,Object>> freeCreationSections(TenantContext context,Map<String,Object> row) {
        var task=freeCreations.detail(context.tenantId(),number(row,"id"));
        String prompt=text(task.get("prompt"));
        var settings=fields("模型",task.get("modelName"));
        var parameters=mapper.valueToTree(task.get("parameters"));
        Map<String,String> labels=Map.ofEntries(Map.entry("aspectRatio","比例"),Map.entry("count","数量"),Map.entry("quality","质量"),
            Map.entry("outputFormat","格式"),Map.entry("size","尺寸"),Map.entry("negativePrompt","负向提示词"),
            Map.entry("durationSeconds","时长（秒）"),Map.entry("resolution","分辨率"),Map.entry("intelligentDuration","智能时长"),
            Map.entry("generateAudio","生成音频"),Map.entry("watermark","水印"));
        parameters.fields().forEachRemaining(entry->{if(labels.containsKey(entry.getKey())) settings.addAll(fields(labels.get(entry.getKey()),entry.getValue().asText()));});
        List<Map<String,Object>> sections=new ArrayList<>();
        sections.add(section("submission","保存的生成提示词","TEXT",available(prompt),prompt,List.of(),List.of(),more(prompt)));
        sections.add(section("settings","生成设置","FIELDS","AVAILABLE",null,settings,List.of(),false));
        String kind=String.valueOf(row.get("subtype"));
        var outputs=freeCreationItems(context,row,"OUTPUT",kind);
        sections.add(section("results","生成结果",kind,outputs.isEmpty()?"PENDING":"AVAILABLE",null,List.of(),firstPage(outputs),outputs.size()>20));
        for(String refKind:List.of("IMAGE","VIDEO","AUDIO")) {
            var references=freeCreationItems(context,row,"REFERENCE",refKind);
            if(!references.isEmpty()) sections.add(section("references-"+refKind,"参考"+Map.of("IMAGE","图片","VIDEO","视频","AUDIO","音频").get(refKind),refKind,"AVAILABLE",null,List.of(),firstPage(references),references.size()>20));
        }
        if(task.get("errorMessage")!=null) sections.add(section("error","失败原因","TEXT","AVAILABLE",text(task.get("errorMessage")),List.of(),List.of(),false));
        return sections;
    }

    private List<Map<String,Object>> freeCreationItems(TenantContext context,Map<String,Object> row,String role,String kind) {
        if("OUTPUT".equals(role) && !"SUCCEEDED".equals(row.get("domain_status"))) return List.of();
        return freeCreationMedia.items(number(row,"id"),role).stream().filter(item->kind.equals(item.kind)).map(item->{
            Map<String,Object> result=new LinkedHashMap<>();
            result.put("id",item.id);result.put("fileName",item.fileName);result.put("width",item.width);result.put("height",item.height);
            result.put("url",freeCreationMedia.grant(context,item,"IMAGE".equals(kind)));
            result.put("thumbnailUrl",!"AUDIO".equals(kind) && ("IMAGE".equals(kind) || item.thumbnailKey!=null)?freeCreationMedia.grant(context,item,true):null);
            result.put("downloadUrl",freeCreationMedia.grant(context,item,false));
            result.put("downloadSource",Map.of("kind","OUTPUT".equals(role)?"FREE_CREATION":"FREE_REFERENCE","id",item.id,"parentId",item.creationId));
            return result;
        }).toList();
    }

    private List<Map<String,Object>> avatarSections(long tenant,long id) {
        var task=one("select title,variant_id,source_image_result_id,provider_group_id,provider_asset_id,provider_project,status,phase,result_storage_path,error_code,error_message from virtual_avatar_task where tenant_id=? and id=?",tenant,id);
        return List.of(section("submission","角色形态图","FIELDS","AVAILABLE",null,
                fields("角色与形态",task.get("title"),"形态编号",task.get("variant_id"),"原图编号",task.get("source_image_result_id")),List.of(),false),
            section("results","私域虚拟人像入库结果","FIELDS","AVAILABLE",null,
                fields("处理阶段",task.get("phase"),"状态",task.get("status"),"素材库项目",task.get("provider_project"),"素材组 ID",task.get("provider_group_id"),
                    "资产 ID",task.get("provider_asset_id"),"已保存",text(task.get("result_storage_path")).isBlank()?"否":"是",
                    "错误代码",task.get("error_code"),"失败原因",task.get("error_message")),List.of(),false));
    }

    private List<Map<String,Object>> imageSections(long tenant,long id) {
        Map<String,Object> task=one("select project_id,prompt,negative_prompt,reference_images,model,provider_code,(select name from ai_model where id=ai_image_task.model_id) model_name,(select name from ai_provider where code=ai_image_task.provider_code limit 1) provider_name,aspect_ratio,image_count,style,quality,seed,status,error_message from ai_image_task where tenant_id=? and id=?",tenant,id);
        String prompt=text(task.get("prompt"));
        List<Map<String,Object>> results=sql.queryForList("select id,image_url,thumbnail_url,width,height,file_size,is_selected,status from ai_image_result where tenant_id=:tenant and task_id=:task order by id limit 21",Map.of("tenant",tenant,"task",id));
        boolean resultsMore=results.size()>20;
        List<Map<String,Object>> references=referenceReader.imageReferences(task.get("reference_images"));
        return List.of(section("submission","保存的生成提示词","TEXT",available(prompt),prompt,fields("负向提示词",task.get("negative_prompt")),List.of(),more(prompt)),
            section("settings","生成设置","FIELDS","AVAILABLE",null,fields("模型",task.get("model_name")==null?task.get("model"):task.get("model_name"),"服务商",task.get("provider_name")==null?task.get("provider_code"):task.get("provider_name"),"比例",task.get("aspect_ratio"),"数量",task.get("image_count"),"风格",task.get("style"),"质量",task.get("quality"),"种子",task.get("seed")),List.of(),false),
            section("results","生成结果","IMAGE",results.isEmpty()?"PENDING":"AVAILABLE",null,List.of(),
                media(firstPage(results),"image_url",number(task,"project_id"),"IMAGE"),resultsMore),
            section("references","参考素材","IMAGE",references.isEmpty()?"NOT_RECORDED":"AVAILABLE",null,List.of(),references,false));
    }

    private List<Map<String,Object>> processedVideoSections(long tenant,long id,boolean enhance) {
        String table=enhance?"video_enhance_task":"subtitle_erase_task";
        var task=one("select t.*,e.error_message,e.status execution_status from "+table+" t join ai_execution_task e on e.id=t.execution_id where t.tenant_id=? and t.id=?",tenant,id);
        var source=jdbc.queryForList("select id,video_url,cover_url thumbnail_url,width,height,is_selected from ai_video_result where tenant_id=? and project_id=? and id=? and status='ACTIVE'",
            tenant,number(task,"project_id"),number(task,"source_result_id"));
        var output=jdbc.queryForList("select id,video_url,cover_url thumbnail_url,width,height,is_selected from ai_video_result where tenant_id=? and project_id=? and id=? and status='ACTIVE'",
            tenant,number(task,"project_id"),number(task,"result_id"));
        return List.of(section("submission","来源视频","VIDEO",source.isEmpty()?"DELETED":"AVAILABLE",null,List.of(),media(source,"video_url",number(task,"project_id"),"VIDEO"),false),
            enhance ? section("settings","增强设置","FIELDS","AVAILABLE",null,fields("处理方式",
                Math.min(number(task,"source_width"),number(task,"source_height"))<1080?"综合增强 + 超分辨率":"综合增强",
                "原始分辨率",task.get("source_width")+" × "+task.get("source_height"),"来源视频版本",task.get("source_result_id"),
                "失败原因",failure(task.get("error_message"))),List.of(),false)
            : section("settings","擦除设置","FIELDS","AVAILABLE",null,fields("擦除方式","REGION".equals(task.get("method"))?"指定区域擦除":"智能擦除",
                "处理版本","PRO".equals(task.get("quality"))?"精细化版":"标准版","来源视频版本",task.get("source_result_id"),"失败原因",failure(task.get("error_message"))),List.of(),false),
            section("results",enhance?"增强结果":"擦除结果","VIDEO",output.isEmpty()?("SUCCEEDED".equals(task.get("execution_status"))&&task.get("result_id")!=null?"DELETED":"FAILED".equals(task.get("execution_status"))?"NOT_RECORDED":"PENDING"):"AVAILABLE",null,List.of(),
                media(output,"video_url",number(task,"project_id"),"VIDEO"),false));
    }

    private List<Map<String,Object>> videoSections(long tenant,long id,long resultTask) {
        Map<String,Object> task=one("select project_id,prompt,negative_prompt,first_frame_url,last_frame_url,reference_images,model,provider_code,(select name from ai_model where id=ai_video_task.model_id) model_name,(select name from ai_provider where code=ai_video_task.provider_code limit 1) provider_name,duration_seconds,aspect_ratio,resolution,motion_strength,camera_movement,random_seed from ai_video_task where tenant_id=? and id=?",tenant,id);
        String prompt=text(task.get("prompt"));
        List<Map<String,Object>> results=sql.queryForList("select id,video_url,cover_url thumbnail_url,duration_seconds,width,height,file_size,format,is_selected,status from ai_video_result where tenant_id=:tenant and task_id=:task order by id limit 21",Map.of("tenant",tenant,"task",resultTask));
        boolean resultsMore=results.size()>20;
        List<Map<String,Object>> references=referenceReader.videoReferences(tenant,number(task,"project_id"),id,
            task.get("first_frame_url"),task.get("last_frame_url"),task.get("reference_images"));
        return List.of(section("submission","本次提交","TEXT",available(prompt),prompt,fields("负向提示词",task.get("negative_prompt")),List.of(),more(prompt)),
            section("settings","生成设置","FIELDS","AVAILABLE",null,fields("模型",task.get("model_name")==null?task.get("model"):task.get("model_name"),"服务商",task.get("provider_name")==null?task.get("provider_code"):task.get("provider_name"),"时长（秒）",task.get("duration_seconds"),"比例",task.get("aspect_ratio"),"分辨率",task.get("resolution"),"运动强度",task.get("motion_strength"),"镜头运动",task.get("camera_movement"),"随机种子",task.get("random_seed")),List.of(),false),
            section("results","生成结果","VIDEO",mediaAvailability(results,"video_url"),null,List.of(),
                media(firstPage(results),"video_url",number(task,"project_id"),"VIDEO"),resultsMore),
            section("references","参考素材","IMAGE",references.isEmpty()?"NOT_RECORDED":"AVAILABLE",null,List.of(),references,false));
    }

    private List<Map<String,Object>> analysisSections(long tenant,long id) {
        Map<String,Object> task=one("select script_version_id,workflow_code,current_stage,overall_progress,error_message from script_analysis_task where tenant_id=? and id=?",tenant,id);
        Map<String,Object> version=one("select content,version_no from script_version where tenant_id=? and id=?",tenant,number(task,"script_version_id"));
        List<Map<String,Object>> stages=sql.queryForList("select stage_code,status,progress_percent,current_action from script_analysis_stage where task_id=:task order by stage_order",Map.of("task",id));
        List<Map<String,Object>> outcomes=sql.queryForList("select result_type,status from script_analysis_result where task_id=:task order by id limit 20",Map.of("task",id));
        String source=text(version.get("content"));
        return List.of(section("submission","固定剧本版本","TEXT",available(source),source,fields("版本",version.get("version_no")),List.of(),more(source)),
            section("settings","分析设置","FIELDS","AVAILABLE",null,fields("工作流",task.get("workflow_code")),List.of(),false),
            section("results","分析结果","STRUCTURED",outcomes.isEmpty()?"PENDING":"AVAILABLE",null,fields("当前阶段",task.get("current_stage"),"进度",task.get("overall_progress"),"错误",failure(task.get("error_message"))),bounded(outcomes,stages),false));
    }

    private List<Map<String,Object>> reviewSections(long tenant,long id) {
        Map<String,Object> task=one("select script_version_id,review_mode,selected_dimensions_json,review_scope_type,review_scope_json,report_markdown,current_stage,overall_progress,error_message from review_task where tenant_id=? and id=?",tenant,id);
        Map<String,Object> version=one("select content,version_no,file_name from review_script_version where tenant_id=? and id=?",tenant,number(task,"script_version_id"));
        String source=text(version.get("content")), report=text(task.get("report_markdown"));
        return List.of(section("submission","审核原稿","TEXT",available(source),source,fields("版本",version.get("version_no"),"文件",version.get("file_name")),List.of(),more(source)),
            section("settings","审核设置","FIELDS","AVAILABLE",null,fields("模式",task.get("review_mode"),"范围",task.get("review_scope_type"),"维度",task.get("selected_dimensions_json"),"范围详情",task.get("review_scope_json")),List.of(),false),
            section("results","审核结果","TEXT",available(report),report,fields("当前阶段",task.get("current_stage"),"进度",task.get("overall_progress"),"错误",failure(task.get("error_message"))),List.of(),more(report)));
    }

    private List<Map<String,Object>> decompositionSections(long tenant,long id,String type) {
        if(type.equals("VIDEO_DECOMPOSITION")) {
            Map<String,Object> batch=one("select name,model_id,total_episodes,completed_episodes,failed_episodes from video_decomposition_batch where tenant_id=? and id=?",tenant,id);
            List<Map<String,Object>> episodes=sql.queryForList("select episode_no,source_file_name,mime_type,file_size,duration_seconds,status from video_decomposition_episode where tenant_id=:tenant and batch_id=:batch order by episode_no,id limit 21",Map.of("tenant",tenant,"batch",id));
            boolean episodesMore=episodes.size()>20;
            return List.of(section("submission","批次提交","STRUCTURED","AVAILABLE",null,fields("名称",batch.get("name"),"模型",batch.get("model_id"),"总集数",batch.get("total_episodes")),firstPage(episodes),episodesMore),
                section("results","批次进度","BUSINESS_STAGE","AVAILABLE",null,fields("完成",batch.get("completed_episodes"),"失败",batch.get("failed_episodes")),List.of(),false));
        }
        Map<String,Object> episode=one("select batch_id,episode_no,source_file_name,mime_type,file_size,duration_seconds,analysis_version,draft_content,draft_version,confirmed_script_version_id,error_message from video_decomposition_episode where tenant_id=? and id=?",tenant,id);
        Map<String,Object> result=one("select content,format_version from video_decomposition_script_result where tenant_id=? and episode_id=?",tenant,id);
        String output=first(text(result.get("content")),text(episode.get("draft_content")));
        return List.of(section("submission","源视频","FIELDS","AVAILABLE",null,fields("第几集",episode.get("episode_no"),"文件",episode.get("source_file_name"),"类型",episode.get("mime_type"),"大小",episode.get("file_size"),"时长",episode.get("duration_seconds")),List.of(),false),
            section("settings","处理设置","FIELDS","AVAILABLE",null,fields("分析版本",episode.get("analysis_version"),"草稿版本",episode.get("draft_version")),List.of(),false),
            section("results","剧本结果","TEXT",available(output),output,fields("格式版本",result.get("format_version"),"错误",failure(episode.get("error_message"))),List.of(),more(output)));
    }

    private List<Map<String,Object>> storyboardSections(long tenant,long id,String type) {
        if(type.equals("STORYBOARD_BATCH")) {
            Map<String,Object> batch=one("select name,script_id from storyboard_batch where tenant_id=? and id=?",tenant,id);
            List<Map<String,Object>> items=sql.queryForList("select episode_no,episode_id,execution_id from storyboard_batch_item where tenant_id=:tenant and batch_id=:batch order by episode_no,id limit 21",Map.of("tenant",tenant,"batch",id));
            boolean hasMore=items.size()>20;
            return List.of(section("submission","批次提交","STRUCTURED","AVAILABLE",null,fields("名称",batch.get("name"),"剧本",batch.get("script_id")),firstPage(items),hasMore),
                section("results","批次结果","BUSINESS_STAGE","PENDING",null,List.of(),List.of(),false));
        }
        Map<String,Object> item=one("select batch_id,episode_id,episode_no,execution_id from storyboard_batch_item where tenant_id=? and id=?",tenant,id);
        List<Map<String,Object>> results=storyboardResults(tenant,number(item,"execution_id"));
        return List.of(section("submission","分集原文","TEXT","NOT_RECORDED",null,fields("第几集",item.get("episode_no")),List.of(),false),
            section("results","分镜结果","STRUCTURED",results.isEmpty()?"NOT_RECORDED":"AVAILABLE",null,fields("执行来源",item.get("execution_id")),firstPage(results),results.size()>20));
    }

    private List<Map<String,Object>> operationSections(long tenant,long id) {
        Map<String,Object> task=one("select project_id,script_id,operation_type,script_version_id,redacted_input_json,result_type,result_id,status,error_message,execution_id from script_ai_operation where tenant_id=? and id=?",tenant,id);
        Map<String,Object> input=one("select content,version_no from script_version where tenant_id=? and id=?",tenant,number(task,"script_version_id"));
        String source=text(input.get("content"));
        String result="";
        if("SCRIPT_VERSION".equals(task.get("result_type"))) result=text(one("select content from script_version where tenant_id=? and id=?",tenant,number(task,"result_id")).get("content"));
        List<Map<String,Object>> storyboard="STORYBOARD_SET".equals(task.get("result_type")) ? storyboardResults(tenant,number(task,"execution_id")) : List.of();
        Map<String,Object> snapshot="SCOPED_ASSET_REEXTRACTION".equals(task.get("result_type")) ? one("select asset_scope,prompt_policy,model_id,status,total_units,completed_units,failed_units from scoped_asset_reextraction_snapshot where tenant_id=? and operation_id=? and id=?",tenant,id,number(task,"result_id")) : Map.of();
        List<Map<String,Object>> units=snapshot.isEmpty()?List.of():sql.queryForList("select episode_key,status from scoped_asset_reextraction_unit where snapshot_id=:snapshot order by id limit 21",Map.of("snapshot",number(task,"result_id")));
        List<Map<String,Object>> scopedAssets=snapshot.isEmpty()?List.of():sql.queryForList("""
            select 'CHARACTER' asset_type,a.id,a.name,a.status from character_asset a
            where a.tenant_id=:tenant and a.project_id=:project and a.script_id=:script and a.deleted_at is null
              and exists (select 1 from scoped_asset_reextraction_unit u where u.snapshot_id=:snapshot and u.child_run_id=a.generated_by_run_id)
            union all select 'SCENE',a.id,a.name,a.status from scene_asset a
            where a.tenant_id=:tenant and a.project_id=:project and a.script_id=:script and a.deleted_at is null
              and exists (select 1 from scoped_asset_reextraction_unit u where u.snapshot_id=:snapshot and u.child_run_id=a.generated_by_run_id)
            union all select 'PROP',a.id,a.name,a.status from prop_asset a
            where a.tenant_id=:tenant and a.project_id=:project and a.script_id=:script and a.deleted_at is null
              and exists (select 1 from scoped_asset_reextraction_unit u where u.snapshot_id=:snapshot and u.child_run_id=a.generated_by_run_id)
            limit 20
            """,Map.of("tenant",tenant,"project",number(task,"project_id"),"script",number(task,"script_id"),"snapshot",number(task,"result_id")));
        boolean unitsMore=units.size()>20;
        List<Map<String,Object>> structured=!storyboard.isEmpty()?storyboard:bounded(firstPage(units),scopedAssets);
        String resultKind=structured.isEmpty()&&snapshot.isEmpty()?"TEXT":"STRUCTURED";
        String resultAvailability=structured.isEmpty()&&snapshot.isEmpty()?available(result):"AVAILABLE";
        List<Map<String,Object>> resultFields=snapshot.isEmpty()?fields("结果类型",task.get("result_type"),"错误",failure(task.get("error_message"))):fields("资产范围",snapshot.get("asset_scope"),"提示词策略",snapshot.get("prompt_policy"),"模型",snapshot.get("model_id"),"状态",snapshot.get("status"),"总分集",snapshot.get("total_units"),"已完成",snapshot.get("completed_units"),"失败",snapshot.get("failed_units"));
        List<Map<String,Object>> settings=fields("操作类型",task.get("operation_type"),"状态",task.get("status"));
        settings.addAll(operationRequestFields(text(task.get("operation_type")),task.get("redacted_input_json")));
        return List.of(section("submission","固定输入","TEXT",available(source),source,fields("输入版本",input.get("version_no")),List.of(),more(source)),
            section("settings","处理设置","FIELDS","AVAILABLE",null,settings,List.of(),false),
            section("results","本次结果",resultKind,resultAvailability,result,resultFields,structured,more(result)||unitsMore));
    }

    private List<Map<String,Object>> operationRequestFields(String operation,Object stored) {
        if(stored==null || String.valueOf(stored).isBlank()) return List.of();
        try {
            var root=mapper.readTree(String.valueOf(stored));
            LinkedHashMap<String,String> allowed=new LinkedHashMap<>();
            if("SCRIPT_GENERATE".equals(operation)) {
                allowed.put("storyIdea","故事创意");allowed.put("genre","类型");allowed.put("episodeCount","集数");allowed.put("duration","单集时长");allowed.put("mainCharacter","主角");allowed.put("styleRequirement","风格要求");allowed.put("referenceContent","参考内容");
            } else if("SCRIPT_REWRITE".equals(operation)) {
                allowed.put("rewriteType","改写类型");allowed.put("requirement","改写要求");allowed.put("outputLength","输出长度");
            } else if("PROMPT_GENERATE".equals(operation)) {
                allowed.put("targetType","目标类型");allowed.put("targetId","目标编号");
            } else if("STORYBOARD_BREAKDOWN".equals(operation)) {
                allowed.put("episodeId","分集编号");
            }
            List<Map<String,Object>> result=new ArrayList<>();
            allowed.forEach((key,label)->{var value=root.get(key);if(value!=null&&!value.isNull()&&!value.asText().isBlank()) result.add(Map.of("label",label,"value",preview(value.asText())));});
            return result;
        } catch(Exception ignored) { return List.of(); }
    }

    private List<Map<String,Object>> storyboardResults(long tenant,Long executionId) {
        if(executionId==null) return List.of();
        return sql.queryForList("""
            select s.id,s.storyboard_no,substring(s.visual_description,1,2000) visual_description,
              substring(s.dialogue,1,2000) dialogue,substring(s.video_prompt,1,2000) video_prompt
            from storyboard s
            where s.tenant_id=:tenant and s.deleted_at is null and exists (
              select 1 from ai_workflow_agent_run_step step
              join ai_call_log call_log on call_log.id=step.ai_call_log_id and call_log.tenant_id=s.tenant_id
              where step.run_id=s.generated_by_run_id and call_log.execution_id=:execution)
            order by s.storyboard_no,s.id limit 20
            """,Map.of("tenant",tenant,"execution",executionId));
    }

    private Map<String,Object> one(String query,Object... args) { List<Map<String,Object>> rows=jdbc.queryForList(query,args); return rows.isEmpty()?Map.of():rows.get(0); }
    private static String text(Object value) { return value==null?"":String.valueOf(value); }
    private static String first(String a,String b) { return !a.isBlank()?a:b; }
    private static String failure(Object value) { return value==null||String.valueOf(value).isBlank()?null:"任务处理失败，请在原业务页面查看详情"; }
    private static String available(String value) { return value==null||value.isBlank()?"NOT_RECORDED":"AVAILABLE"; }
    private static String mediaAvailability(List<Map<String,Object>> rows,String urlKey) {
        if(rows.isEmpty()) return "PENDING";
        return rows.stream().allMatch(row->text(row.get(urlKey)).isBlank()) ? "DELETED" : "AVAILABLE";
    }
    private static boolean more(String value) { return value!=null&&value.length()>4000; }
    private static String preview(String value) { return value==null?null:value.length()>4000?value.substring(0,4000):value; }
    private static List<Map<String,Object>> fields(Object... values) {
        List<Map<String,Object>> result=new ArrayList<>();
        for(int i=0;i<values.length;i+=2) if(values[i+1]!=null && !String.valueOf(values[i+1]).isBlank()) result.add(Map.of("label",String.valueOf(values[i]),"value",preview(String.valueOf(values[i+1]))));
        return result;
    }
    private static List<Map<String,Object>> media(List<Map<String,Object>> rows,String urlKey,Long projectId,String type) {
        return rows.stream().map(row->{
            Map<String,Object> item=new LinkedHashMap<>();
            Long id=number(row,"id"); item.put("id",id);
            if("VIDEO".equals(type) && projectId!=null && id!=null) {
                item.put("url","/api/projects/"+projectId+"/ai-video-results/"+id+"/playback");
                item.put("thumbnailUrl",text(row.get("thumbnail_url")).isBlank()?null:
                    "/api/projects/"+projectId+"/ai-video-results/"+id+"/cover");
                item.put("downloadUrl","/api/projects/"+projectId+"/ai-video-results/"+id+"/download-file");
            } else {
                String display=text(row.get("thumbnail_url"));
                item.put("url",preview(display)); item.put("thumbnailUrl",preview(display));
                if(projectId!=null&&id!=null)
                    item.put("downloadUrl","/api/projects/"+projectId+"/ai-image-results/"+id+"/download");
            }
            item.put("width",row.get("width")); item.put("height",row.get("height"));
            item.put("selected",truth(row.get("is_selected"))); return item;
        }).toList();
    }
    private static List<Map<String,Object>> firstPage(List<Map<String,Object>> rows) { return rows.size()>20?rows.subList(0,20):rows; }
    private static List<Map<String,Object>> bounded(List<Map<String,Object>>... groups) {
        List<Map<String,Object>> result=new ArrayList<>(); for(List<Map<String,Object>> group:groups) for(Map<String,Object> item:group) if(result.size()<20) result.add(item); return result;
    }
    private static Map<String,Object> section(String key,String title,String kind,String availability,String body,List<Map<String,Object>> fields,List<Map<String,Object>> items,boolean hasMore) {
        Map<String,Object> section=new LinkedHashMap<>(); section.put("key",key);section.put("title",title);section.put("kind",kind);section.put("availability",availability);section.put("preview",preview(body));section.put("fields",fields);section.put("items",items);section.put("hasMore",hasMore);return section;
    }

    public Page children(long tenantId,String key,ProductionTaskQuery query) {
        Access a=access(tenantId); Map<String,Object> parent=requireRow(a,key);
        Predicate p=predicate(a,query);
        p.params.put("parentType",parent.get("type"));p.params.put("parent",parent.get("id"));
        return page(a,query,p.text+" and t.parent_type=:parentType and t.parent_id=:parent",p.params);
    }

    private List<Map<String,Object>> present(Access a,List<Map<String,Object>> rows) {
        if(rows.isEmpty()) return List.of();
        Set<Long> projectIds=new HashSet<>(),userIds=new HashSet<>();
        rows.forEach(r->{if(number(r,"project_id")!=null) projectIds.add(number(r,"project_id"));userIds.add(number(r,"created_by"));});
        Map<Long,String> projectNames=new HashMap<>(),userNames=new HashMap<>();
        Map<Long,Set<String>> projectPermissions=new HashMap<>();
        boolean wide = permissions.canAccessTeamProjects(a.context);
        Map<String,Object> params=new HashMap<>();params.put("tenant",a.context.tenantId());params.put("user",a.context.userId());
        if(!projectIds.isEmpty()) {
            params.put("projects",projectIds);
            sql.query("select id,name from project where tenant_id=:tenant and id in (:projects) and deleted_at is null",params,
                rs->{projectNames.put(rs.getLong(1),rs.getString(2));});
            if(wide) projectNames.keySet().forEach(id->projectPermissions.put(id,a.permissions));
            else sql.query("""
                select pm.project_id,p.code from project_member pm
                join project_role pr on pr.id=pm.role_id and pr.tenant_id=pm.tenant_id and pr.project_id=pm.project_id and pr.status='ACTIVE'
                join project_role_permission rp on rp.role_id=pr.id and rp.tenant_id=pr.tenant_id and rp.project_id=pr.project_id
                join permission p on p.id=rp.permission_id
                where pm.tenant_id=:tenant and pm.user_id=:user and pm.status='ACTIVE' and pm.project_id in (:projects)
                """,params,rs->{projectPermissions.computeIfAbsent(rs.getLong(1),id->new HashSet<>()).add(rs.getString(2));});
        }
        projectPermissions.replaceAll((id, grants) -> wide
            || grants.contains("MENU:PROJECTS") ? a.permissions : Set.of());
        params.put("users",userIds);
        sql.query("""
            select u.id,u.nickname,m.status from app_user u
            left join tenant_member m on m.user_id=u.id and m.tenant_id=:tenant where u.id in (:users)
            """,params,rs->{userNames.put(rs.getLong(1),rs.getString(2)+("ACTIVE".equals(rs.getString(3))?"":"（已离开团队）"));});
        List<Map<String,Object>> result=new ArrayList<>();
        Set<String> warnings=warningKeys(a,rows);
        Set<String> mediaDestinations=mediaDestinations(a,rows);
        for(Map<String,Object> row:rows) {
            Long project=number(row,"project_id"),creator=number(row,"created_by");
            Set<String> effective=project==null?a.permissions:projectPermissions.getOrDefault(project,Set.of());
            boolean view=project==null || (projectNames.containsKey(project) && (MenuAuthorization.allows(effective, "PROJECT:VIEW")));
            String type=(String)row.get("type"), state=(String)row.get("status_group");
            Map<String,Object> item=new LinkedHashMap<>();
            item.put("taskKey",type+":"+number(row,"id"));item.put("type",type);
            item.put("title",view?row.get("title"):"项目任务（访问受限）");
            if(view && type.equals("SCRIPT_OPERATION")) item.put("title",OPERATION_NAMES.getOrDefault(String.valueOf(row.get("subtype")),"剧本处理")+" #"+number(row,"id"));
            item.put("projectId",view?project:null);item.put("projectName",view?projectNames.get(project):null);
            item.put("creatorId",creator);item.put("creatorName",userNames.getOrDefault(creator,"已离开团队的成员"));
            item.put("statusGroup",state);item.put("domainStatus",row.get("domain_status"));
            item.put("progress",view?row.get("progress"):null);item.put("phase",view?row.get("phase"):null);
            item.put("createdAt",row.get("created_at"));item.put("completedAt",row.get("completed_at"));
            item.put("restricted",!view);
            Map<String,Long> counts=new LinkedHashMap<>();
            for(String c:List.of("total","success","failed","canceled","running","queued","waiting")) counts.put(c,view?number(row,"child_"+c):0L);
            item.put("childCounts",counts);
            item.put("rootExecutionId",view?number(row,"root_execution_id"):null);
            item.put("sourceExecutionId",view?number(row,"source_execution_id"):null);
            String destination=view?destination(type,number(row,"id"),project,(String)row.get("subtype")):null;
            if(a.context.isPlatformReader() && destination!=null && !destination.startsWith("/projects/")) destination=null;
            if(type.equals("IMAGE") && (!MenuAuthorization.allows(effective, "AI_IMAGE_TASK:VIEW") || !mediaDestinations.contains((String)item.get("taskKey")))) destination=null;
            if(List.of("SUBTITLE_ERASE","VIDEO_ENHANCE").contains(type) && !MenuAuthorization.allows(effective, "AI_VIDEO_TASK:VIEW")) destination=null;
            if(type.equals("VIDEO") && (!MenuAuthorization.allows(effective, "AI_VIDEO_TASK:VIEW") || !mediaDestinations.contains((String)item.get("taskKey")))) destination=null;
            if(List.of("STORYBOARD_BATCH","STORYBOARD_ITEM").contains(type) && !MenuAuthorization.allows(effective, "STORYBOARD:VIEW")) destination=null;
            if(type.equals("VIRTUAL_AVATAR") && !MenuAuthorization.allows(effective, "ELEMENT:VIEW")) destination=null;
            boolean ownReviewProject=String.valueOf(a.context.userId()).equals(row.get("subtype"));
            if(project==null && "REVIEW".equals(type) && !ownReviewProject && !wide) destination=null;
            item.put("destination",destination);
            item.put("resultSummary",view && "SUCCEEDED".equals(state)?(destination==null?"已完成，当前结果入口不可用":"已完成，可返回业务查看结果"):null);
            boolean warning=String.valueOf(row.get("domain_status")).contains("WARNING") || warnings.contains("E:"+number(row,"execution_id")) || (type.equals("STORYBOARD_BATCH") && warnings.contains("B:"+number(row,"id")));
            item.put("warningSummary",view && warning?"已生成内容含警告，请返回业务查看说明。":null);
            if(view && !ProductionTaskSources.KNOWN_STATES.contains(String.valueOf(row.get("domain_status")))) item.put("warningSummary","历史任务状态无法识别，已归入异常任务，请返回业务核实。");
            List<String> actions=new ArrayList<>();if(destination!=null) actions.add("OPEN");
            if(view && !a.context.isPlatformReader() && creator.equals(a.context.userId())) {
                if(type.equals("FREE_CREATION")) actions.addAll(com.antshorttv.freecreation.FreeCreationService.controlActions(
                    "QUEUED".equals(state)?"PENDING":String.valueOf(row.get("domain_status"))));
                boolean active=List.of("QUEUED","RUNNING").contains(state);
                if(type.equals("VIRTUAL_AVATAR") && state.equals("FAILED") && truth(row.get("retryable"))
                    && Set.of("ELEMENT:VIEW","ELEMENT:EDIT","AI_SERVICE:USE").stream().allMatch(code->MenuAuthorization.allows(effective,code))) actions.add("RETRY");
                if(List.of("SUBTITLE_ERASE","VIDEO_ENHANCE").contains(type) && state.equals("FAILED") && truth(row.get("retryable"))
                    && Set.of("AI_VIDEO_TASK:VIEW","AI_VIDEO_TASK:CREATE","AI_SERVICE:USE").stream().allMatch(code->MenuAuthorization.allows(effective,code))) actions.add("RETRY");
                if(type.equals("IMAGE") && active && number(row,"execution_id")!=null && MenuAuthorization.allows(effective, "AI_IMAGE_TASK:CANCEL")) actions.add("CANCEL");
                if(type.equals("VIDEO") && active && !"智能虚拟化中".equals(row.get("phase")) && MenuAuthorization.allows(effective, "AI_VIDEO_TASK:CANCEL")) actions.add("CANCEL");
                if(type.equals("IMAGE") && state.equals("SUCCEEDED") && number(row,"execution_id")!=null
                    && !"VISUAL_VARIANT".equals(row.get("subtype"))
                    && MenuAuthorization.allows(effective, "AI_IMAGE_TASK:CREATE")) actions.add("REGENERATE");
                String operationPermission=type.equals("STORYBOARD_ITEM")?"STORYBOARD:AI_BREAKDOWN":OPERATION_PERMISSIONS.get(String.valueOf(row.get("subtype")));
                if(List.of("SCRIPT_OPERATION","STORYBOARD_ITEM").contains(type) && Objects.equals(number(row,"execution_user"),creator)
                    && MenuAuthorization.allows(effective, "AI_SERVICE:USE") && operationPermission!=null && MenuAuthorization.allows(effective, operationPermission)) {
                    if(active) actions.add("CANCEL");
                    if(List.of("FAILED","TIMED_OUT").contains(String.valueOf(row.get("domain_status"))) && truth(row.get("retryable"))) actions.add("RETRY");
                }
                if(type.equals("VIDEO_EPISODE") && state.equals("FAILED") && number(row,"execution_id")!=null && truth(row.get("retryable"))
                    && (project==null || MenuAuthorization.allows(effective, "AI_SERVICE:USE"))) actions.add("RETRY");
                if(type.equals("REVIEW") && (project==null ? ownReviewProject || wide : MenuAuthorization.allows(effective, "AI_SERVICE:USE"))) {
                    if(active && number(row,"execution_id")!=null) actions.add("CANCEL");
                    if("FAILED".equals(row.get("domain_status")) && number(row,"execution_id")!=null && truth(row.get("retryable"))) actions.add("RETRY");
                }
            }
            item.put("allowedActions",actions);result.add(item);
        }
        return result;
    }

    private Set<String> warningKeys(Access a,List<Map<String,Object>> rows) {
        List<Long> executions=rows.stream().filter(r->"SUCCEEDED".equals(r.get("status_group"))).map(r->number(r,"execution_id")).filter(Objects::nonNull).toList();
        List<Long> batches=rows.stream().filter(r->"STORYBOARD_BATCH".equals(r.get("type"))).map(r->number(r,"id")).toList();
        if(executions.isEmpty() && batches.isEmpty()) return Set.of();
        Set<String> keys=new HashSet<>();
        sql.query("""
            select distinct cl.execution_id, bi.batch_id from storyboard s
            join ai_workflow_agent_run_step step on step.run_id=s.generated_by_run_id
            join ai_call_log cl on cl.id=step.ai_call_log_id and cl.tenant_id=s.tenant_id
            left join storyboard_batch_item bi on bi.execution_id=cl.execution_id and bi.tenant_id=s.tenant_id
            where s.tenant_id=:tenant and s.deleted_at is null
              and (cl.execution_id in (:executions) or bi.batch_id in (:batches))
              and regexp_like(s.shot_plan_json,:pattern)
            """,Map.of("tenant",a.context.tenantId(),"executions",executions.isEmpty()?List.of(-1L):executions,
                "batches",batches.isEmpty()?List.of(-1L):batches,
                "pattern","\"(warnings|classificationWarnings)\"\\s*:\\s*\\[\\s*[^\\s\\]]"),rs->{
                    keys.add("E:"+rs.getLong(1)); if(rs.getObject(2)!=null) keys.add("B:"+rs.getLong(2));
                });
        return keys;
    }

    private Set<String> mediaDestinations(Access a,List<Map<String,Object>> rows) {
        Set<String> available=new HashSet<>();
        List<Long> images=rows.stream().filter(r->"IMAGE".equals(r.get("type"))).map(r->number(r,"id")).toList();
        List<Long> videos=rows.stream().filter(r->"VIDEO".equals(r.get("type"))).map(r->number(r,"id")).toList();
        if(!images.isEmpty()) {
            List<String> targets=new ArrayList<>();
            Map.of("CHARACTER","character_asset","SCENE","scene_asset","PROP","prop_asset","STORYBOARD","storyboard","VISUAL_VARIANT","asset_visual_variant")
                .forEach((type,table)->targets.add("(t.target_type='"+type+"' and exists (select 1 from "+table+" a where a.id=t.target_id and a.tenant_id=t.tenant_id and a.project_id=t.project_id and a.deleted_at is null))"));
            sql.query("select t.id from ai_image_task t where t.tenant_id=:tenant and t.id in (:ids) and ("+String.join(" or ",targets)+")",
                Map.of("tenant",a.context.tenantId(),"ids",images),rs->{available.add("IMAGE:"+rs.getLong(1));});
        }
        if(!videos.isEmpty()) sql.query("""
            select t.id from ai_video_task t join storyboard s on s.id=t.storyboard_id and s.tenant_id=t.tenant_id and s.project_id=t.project_id
            where t.tenant_id=:tenant and t.id in (:ids) and s.deleted_at is null
            """,Map.of("tenant",a.context.tenantId(),"ids",videos),rs->{available.add("VIDEO:"+rs.getLong(1));});
        return available;
    }

    private static String destination(String type,Long id,Long project,String subtype) {
        if(type.equals("FREE_CREATION")) return "/free-creation?creation="+id;
        if(type.equals("REVIEW")) return "/script-review/tasks/"+id;
        if(type.startsWith("VIDEO_DECOMPOSITION")||type.equals("VIDEO_EPISODE")) return "/video-script-decomposition";
        if(project==null) return null;
        if(List.of("SUBTITLE_ERASE","VIDEO_ENHANCE").contains(type)) {
            if(subtype==null || !subtype.matches("[0-9]+:[0-9]+")) return null;
            String[] target=subtype.split(":");
            return "/projects/"+project+"/production-workbench/storyboard?episodeNo="+target[0]+"&current=1&storyboardId="+target[1];
        }
        String section=List.of("SCRIPT_ANALYSIS","SCRIPT_OPERATION").contains(type)?"script":"storyboard";
        if(type.equals("VIDEO")) section="video";
        if(type.equals("VIRTUAL_AVATAR")) section="settings";
        if(type.equals("IMAGE") && !"STORYBOARD".equals(subtype)) section="settings";
        if(type.equals("SCRIPT_OPERATION") && "STORYBOARD_BREAKDOWN".equals(subtype)) section="storyboard";
        return "/projects/"+project+"/production-workbench/"+section;
    }
    private static Long resultTaskId(Map<String,Object> row) {
        if("VIDEO".equals(row.get("type")) && row.get("subtype")!=null) return Long.valueOf(String.valueOf(row.get("subtype")));
        return number(row,"id");
    }
    static Long number(Map<String,Object> row,String key) {Object value=row.get(key);return value instanceof Number n?n.longValue():null;}
    static boolean truth(Object value) {return Boolean.TRUE.equals(value) || value instanceof Number n && n.intValue()!=0;}
    static BusinessException denied() {return new BusinessException(ErrorCode.FORBIDDEN,"无权访问或操作该生产任务。");}
    static BusinessException invalid() {return new BusinessException(ErrorCode.VALIDATION_ERROR,"任务查询参数无效。");}
}

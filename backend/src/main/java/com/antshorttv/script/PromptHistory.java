package com.antshorttv.script;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.AiExecutionClaim;
import com.antshorttv.execution.AiExecutionClaimLostException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.*;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PromptHistory {
    record Scope(Long tenant,Long project,Long board) {}
    record Action(@NotNull @Positive Long parentId, @NotNull JsonNode document,
                  @NotNull @Pattern(regexp="APPLY|CONFIRM|RESTORE|UNDO") String kind,
                  @NotBlank @Size(max=2000) String instruction) {}
    record Version(long id,Long parentId,String kind,String author,String createdAt,String instruction,
                   JsonNode initial,JsonNode document,List<PromptRevision.Range> ranges,List<String> notes,
                   List<String> requirements,List<PromptRevision.Question> questions) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    PromptHistory(JdbcTemplate jdbc,ObjectMapper json) {
        this.jdbc=jdbc;
        this.json=json;
    }

    List<Version> list(Scope scope) { return read(scope,null,null); }

    Version byExecution(Scope scope,Long execution) {
        return read(scope,null,execution).stream().findFirst().orElse(null);
    }

    Version require(Scope scope,Long id) {
        if(id==null) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"缺少历史版本。");
        return read(scope,id,null).stream().findFirst().orElseThrow(()->
            new BusinessException(ErrorCode.NOT_FOUND,"该分镜没有此版本。"));
    }

    private List<Version> read(Scope scope,Long id,Long execution) {
        return jdbc.query("""
            select v.*,u.nickname from storyboard_prompt_version v
            left join app_user u on u.id=v.created_by
            left join ai_execution_task t on t.id=v.execution_id
            where v.tenant_id=? and v.project_id=? and v.storyboard_id=?
              and (v.execution_id is null or t.status='SUCCEEDED')
              and (? is null or v.id=?) and (? is null or v.execution_id=?)
            order by v.id desc
            """,(rs,row)->{
                try {
                    var result=json.readValue(rs.getString("result_json"),PromptRevision.Result.class);
                    return new Version(rs.getLong("id"),rs.getObject("parent_id",Long.class),rs.getString("kind"),
                        rs.getString("nickname")==null?"成员 "+rs.getLong("created_by"):rs.getString("nickname"),
                        rs.getTimestamp("created_at").toLocalDateTime().toString(),rs.getString("instruction"),
                        json.readTree(rs.getString("initial_json")),result.document(),result.ranges(),result.notes(),
                        result.requirements(),result.questions());
                } catch(JsonProcessingException e) { throw new IllegalStateException("优化版本无法读取。",e); }
            },scope.tenant(),scope.project(),scope.board(),id,id,execution,execution);
    }

    @Transactional
    public void draft(Scope scope,Long user,AiExecutionClaim claim,Long parent,String instruction,JsonNode initial,
               PromptRevision.Result result) {
        Long execution=claim.executionId();
        var current=jdbc.queryForList("""
            select id from ai_execution_task where id=? and status='RUNNING' and claim_token=?
            and execution_version=? and claim_expires_at>? for update
            """,Long.class,execution,claim.claimToken(),claim.executionVersion(),LocalDateTime.now());
        if(current.isEmpty()) throw new AiExecutionClaimLostException(execution);
        int updated=jdbc.update("update storyboard_prompt_optimization set candidate=? where execution_id=? and tenant_id=?",
            result.document().toString(),execution,scope.tenant());
        if(updated!=1) throw new AiExecutionClaimLostException(execution);
        // A reclaimed attempt may replace its own unfinished draft, never a published version.
        jdbc.update("delete from storyboard_prompt_version where execution_id=? and tenant_id=? and project_id=? and storyboard_id=?",
            execution,scope.tenant(),scope.project(),scope.board());
        insert(scope,user,execution,parent,"DRAFT",instruction,initial,result);
    }

    Version record(Scope scope,Long user,Action action) {
        var parent=require(scope,action.parentId());
        StoryboardPromptDocuments.validate(action.document());
        if(action.document()==null || action.document().isNull() || action.document().toString().length()>500000)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"提示词文档无效。");
        var result=new PromptRevision.Result(action.document(),List.of(),List.of(),parent.requirements(),List.of());
        long id=insert(scope,user,null,parent.id(),action.kind(),action.instruction(),parent.initial(),result);
        return require(scope,id);
    }

    private long insert(Scope scope,Long user,Long execution,Long parent,String kind,String instruction,
                        JsonNode initial,PromptRevision.Result result) {
        var key=new GeneratedKeyHolder();
        jdbc.update(connection->{
            var statement=connection.prepareStatement("""
                insert into storyboard_prompt_version
                (tenant_id,project_id,storyboard_id,execution_id,parent_id,kind,created_by,created_at,instruction,initial_json,result_json)
                values (?,?,?,?,?,?,?,?,?,?,?)
                """,Statement.RETURN_GENERATED_KEYS);
            Object[] args={scope.tenant(),scope.project(),scope.board(),execution,parent,kind,user,LocalDateTime.now(),
                instruction,initial.toString(),json.valueToTree(result).toString()};
            for(int i=0;i<args.length;i++) statement.setObject(i+1,args[i]);
            return statement;
        },key);
        return key.getKey().longValue();
    }
}

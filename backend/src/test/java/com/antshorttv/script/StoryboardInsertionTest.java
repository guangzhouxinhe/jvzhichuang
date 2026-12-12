package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.antshorttv.project.ProjectAccessContext;
import com.antshorttv.project.ProjectAccessResolver;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class StoryboardInsertionTest {
    @Autowired ScriptWorkflowService service;
    @Autowired JdbcTemplate jdbc;
    @MockBean TenantContextResolver tenants;
    @MockBean ProjectAccessResolver projects;
    @MockBean ProjectPermissionGuard permissions;

    @BeforeEach void seed() {
        when(tenants.requireActiveMember(98101L)).thenReturn(new TenantContext(1L,98101L,1L,"OWNER"));
        when(projects.requireView(98101L,98102L)).thenReturn(mock(ProjectAccessContext.class));
        jdbc.update("insert into project(id,tenant_id,name,code,owner_id,status,created_by,created_at,updated_at) values(98102,98101,'Insert','insert-test',1,'ACTIVE',1,now(),now())");
        jdbc.update("insert into script(id,tenant_id,project_id,title,source_type,content,status,created_by,created_at,updated_at) values(98103,98101,98102,'Insert','MANUAL_EDIT','text','DRAFT',1,now(),now())");
        jdbc.update("insert into script_episode(id,tenant_id,project_id,script_id,stable_key,episode_no,title,content,content_fingerprint,reconciliation_status,status,created_at,updated_at) values(98104,98101,98102,98103,'insert-episode',1,'Insert','text','insert-fp','MATCHED','ACTIVE',now(),now())");
        for (int i=1;i<=3;i++) jdbc.update("insert into storyboard(id,tenant_id,project_id,episode_no,shot_no,storyboard_no,visual_description,status,created_by,created_at,updated_at) values(?,98101,98102,1,?,77,'original','DRAFT',1,now(),now())",98110+i,i);
        jdbc.update("update storyboard set script_id=98103,episode_id=98104 where project_id=98102");
    }
    private InsertStoryboardRequest request(String position) {
        return new InsertStoryboardRequest(98112L, position,
            new SaveStoryboardRequest(1,null,null,null,"中景","new",null,null,null,null,null,null,5,null,null,null,"DRAFT"));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "98111,BEFORE,0,1", "98111,AFTER,1,2", "98112,BEFORE,1,2",
        "98112,AFTER,2,3", "98113,BEFORE,2,3", "98113,AFTER,3,4"
    })
    void insertsAtEveryAnchorBoundary(long anchor, String direction, int index, int number) {
        var result = service.insertStoryboard(98101L,98102L,
            new InsertStoryboardRequest(anchor,direction,request(direction).values()),"matrix",null);
        var expected = new java.util.ArrayList<>(java.util.List.of(98111L,98112L,98113L));
        expected.add(index,result.id());
        assertThat(jdbc.queryForList("select id from storyboard where project_id=98102 order by shot_no,id",Long.class))
            .containsExactlyElementsOf(expected);
        assertThat(result.shotNo()).isEqualTo(number);
        assertThat(result.position()).isEqualTo(index);
        assertThat(jdbc.queryForObject("select visual_description from storyboard where id=?",String.class,result.id())).isEqualTo("new");
    }
    @Test void insertsBeforeAndPreservesOriginalIdentityAndBusinessNumber() {
        var result=service.insertStoryboard(98101L,98102L,request("BEFORE"),"insert-before",null);
        assertThat(result.shotNo()).isEqualTo(2);
        assertThat(result.position()).isEqualTo(1);
        assertThat(jdbc.queryForList("select id from storyboard where project_id=98102 order by shot_no",Long.class))
            .containsExactly(98111L,result.id(),98112L,98113L);
        assertThat(jdbc.queryForObject("select storyboard_no from storyboard where id=98112",Integer.class)).isEqualTo(77);
    }
    @Test void insertsAfterAndReplaysWithoutAnotherShift() {
        var first=service.insertStoryboard(98101L,98102L,request("AFTER"),"insert-after",null);
        assertThat(first.shotNo()).isEqualTo(3);
        assertThat(service.insertStoryboard(98101L,98102L,request("AFTER"),"insert-after",null)).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from storyboard where project_id=98102",Integer.class)).isEqualTo(4);
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,request("BEFORE"),"insert-after",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }
    @Test void rejectsDeletedAnchorAndInvalidPositionWithoutShifting() {
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,request("SIDE"),"invalid",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        jdbc.update("update storyboard set deleted_at=now() where id=98112");
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,request("BEFORE"),"deleted",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(jdbc.queryForObject("select shot_no from storyboard where id=98113",Integer.class)).isEqualTo(3);
    }

    @Test void rejectsForeignAnchorAndDuplicateOrdering() {
        var foreign = new InsertStoryboardRequest(999999L,"BEFORE",request("BEFORE").values());
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,foreign,"foreign",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        jdbc.update("update storyboard set shot_no=2 where id=98113");
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,request("BEFORE"),"duplicate",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(jdbc.queryForObject("select count(*) from storyboard_insertion_request where project_id=98102",Integer.class)).isZero();
    }

    @Test void insertsAtBothEndsAndKeepsOtherEpisodesUnchanged() {
        jdbc.update("insert into storyboard(id,tenant_id,project_id,episode_no,shot_no,visual_description,status,created_by,created_at,updated_at) values(98120,98101,98102,2,1,'other','DRAFT',1,now(),now())");
        var first = service.insertStoryboard(98101L,98102L,
            new InsertStoryboardRequest(98111L,"BEFORE",request("BEFORE").values()),"first",null);
        var last = service.insertStoryboard(98101L,98102L,
            new InsertStoryboardRequest(98113L,"AFTER",request("AFTER").values()),"last",null);
        assertThat(first.shotNo()).isEqualTo(1);
        assertThat(last.shotNo()).isEqualTo(5);
        assertThat(jdbc.queryForObject("select shot_no from storyboard where id=98120",Integer.class)).isEqualTo(1);
    }

    @Test void preservesGapsAndRejectsCrossEpisodePayload() {
        jdbc.update("update storyboard set shot_no=8 where id=98113");
        var result=service.insertStoryboard(98101L,98102L,request("AFTER"),"gap",null);
        assertThat(result.shotNo()).isEqualTo(3);
        assertThat(jdbc.queryForObject("select shot_no from storyboard where id=98113",Integer.class)).isEqualTo(9);
        var values=new SaveStoryboardRequest(2,null,null,null,null,"wrong episode",null,null,null,null,null,null,null,null,null,null,"DRAFT");
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,new InsertStoryboardRequest(98112L,"BEFORE",values),"cross",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void serializesConcurrentInsertionsAndConcurrentReplay() throws Exception {
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var caller = new ThreadLocal<Long>();
        when(tenants.requireActiveMember(98101L)).thenAnswer(invocation ->
            new TenantContext(caller.get() == null ? 1L : caller.get(),98101L,1L,"OWNER"));
        try {
            for (boolean sameKey : new boolean[] {false,true}) {
                var start = new java.util.concurrent.CountDownLatch(1);
                var one = executor.submit(() -> { start.await(); return service.insertStoryboard(
                    98101L,98102L,request("AFTER"),sameKey ? "shared" : "one",null); });
                var two = executor.submit(() -> { start.await(); return service.insertStoryboard(
                    98101L,98102L,request("AFTER"),sameKey ? "shared" : "two",null); });
                start.countDown();
                var first = one.get(20,java.util.concurrent.TimeUnit.SECONDS);
                var second = two.get(20,java.util.concurrent.TimeUnit.SECONDS);
                if (sameKey) assertThat(first).isEqualTo(second);
                else assertThat(first.id()).isNotEqualTo(second.id());
            }
            assertThat(jdbc.queryForList("select shot_no from storyboard where project_id=98102 order by shot_no",Integer.class))
                .containsExactly(1,2,3,4,5,6);
            var start = new java.util.concurrent.CountDownLatch(1);
            var firstUser = executor.submit(() -> {
                caller.set(101L);
                try { start.await(); return service.insertStoryboard(98101L,98102L,request("AFTER"),"per-user",null); }
                finally { caller.remove(); }
            });
            var secondUser = executor.submit(() -> {
                caller.set(102L);
                try { start.await(); return service.insertStoryboard(98101L,98102L,request("AFTER"),"per-user",null); }
                finally { caller.remove(); }
            });
            start.countDown();
            var first = firstUser.get(20,java.util.concurrent.TimeUnit.SECONDS);
            var second = secondUser.get(20,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(first.id()).isNotEqualTo(second.id());
            caller.set(101L);
            assertThat(service.insertStoryboard(98101L,98102L,request("AFTER"),"per-user",null)).isEqualTo(first);
            caller.set(102L);
            assertThat(service.insertStoryboard(98101L,98102L,request("AFTER"),"per-user",null)).isEqualTo(second);
            assertThat(jdbc.queryForList("select shot_no from storyboard where project_id=98102 order by shot_no",Integer.class))
                .containsExactly(1,2,3,4,5,6,7,8);
        } finally {
            caller.remove();
            executor.shutdownNow();
            executor.awaitTermination(25,java.util.concurrent.TimeUnit.SECONDS);
            jdbc.update("delete from storyboard_insertion_request where project_id=98102");
            jdbc.update("delete from storyboard where project_id=98102");
            jdbc.update("delete from script_episode where project_id=98102");
            jdbc.update("delete from script where project_id=98102");
            jdbc.update("delete from project where id=98102");
        }
    }

    @Test void rejectsUsersWithoutEditPermission() {
        doThrow(new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.FORBIDDEN,"Denied"))
            .when(permissions).require(98101L,98102L,"STORYBOARD:EDIT");
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,request("BEFORE"),"denied",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(jdbc.queryForObject("select count(*) from storyboard where project_id=98102",Integer.class)).isEqualTo(3);
    }

    @Test void excludesHistoricalEpisodeAndOtherScriptRowsFromInsertion() {
        jdbc.update("insert into storyboard(id,tenant_id,project_id,script_id,episode_id,episode_no,shot_no,visual_description,status,created_by,created_at,updated_at) values(98150,98101,98102,98103,98000,1,2,'historical episode','DRAFT',1,now(),now())");
        jdbc.update("insert into storyboard(id,tenant_id,project_id,script_id,episode_no,shot_no,visual_description,status,created_by,created_at,updated_at) values(98151,98101,98102,98001,1,2,'historical script','DRAFT',1,now(),now())");
        var result = service.insertStoryboard(98101L,98102L,request("BEFORE"),"current-scope",null);
        assertThat(result.position()).isEqualTo(1);
        assertThat(jdbc.queryForList("select id from storyboard where episode_id=98104 order by shot_no,id",Long.class))
            .containsExactly(98111L,result.id(),98112L,98113L);
        assertThat(jdbc.queryForList("select shot_no from storyboard where id in (98150,98151) order by id",Integer.class))
            .containsExactly(2,2);
        assertThatThrownBy(() -> service.insertStoryboard(98101L,98102L,
            new InsertStoryboardRequest(98150L,"AFTER",request("AFTER").values()),"historical-anchor",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    @Test void preservesMediaAndFrozenContinuationWhenOrderingChanges() {
        jdbc.update("update storyboard set first_frame_image_id=811,first_frame_url='frame',current_video_result_id=812,current_video_material_id=813,current_video_url='video' where id=98112");
        jdbc.update("insert into video_continuation_settings values(98101,98102,98112,true,814,true,now())");
        jdbc.update("insert into ai_video_task(id,tenant_id,project_id,storyboard_id,provider_code,model,prompt,duration_seconds,aspect_ratio,status,created_by,created_at,updated_at) values(98141,98101,98102,98112,'mock','mock','frozen prompt',5,'16:9','RUNNING',1,now(),now())");
        jdbc.update("insert into video_continuation_step(run_id,position_no,storyboard_id,predecessor_storyboard_id,source_result_id,break_before,keep_audio,snapshot_json,status) values(98140,2,98112,98111,814,false,true,'{\"source\":814}','PENDING')");
        jdbc.update("insert into storyboard_asset_reference(tenant_id,project_id,storyboard_id,asset_type,reference_role,sort_order,resolution_status,source_type,source_name,created_by,created_at,updated_at) values(98101,98102,98112,'CHARACTER','PRIMARY',1,'UNRESOLVED','MANUAL','Original',1,now(),now())");
        var binding = jdbc.queryForMap("select * from storyboard_asset_reference where storyboard_id=98112");
        var frozen = jdbc.queryForMap("select * from video_continuation_settings where storyboard_id=98112");
        var step = jdbc.queryForMap("select * from video_continuation_step where run_id=98140");
        var task = jdbc.queryForMap("select * from ai_video_task where id=98141");
        var result = service.insertStoryboard(98101L,98102L,request("BEFORE"),"preserve-media",null);
        var original = jdbc.queryForMap("select first_frame_image_id,first_frame_url,current_video_result_id,current_video_material_id,current_video_url from storyboard where id=98112");
        assertThat(original).containsEntry("first_frame_image_id",811L).containsEntry("first_frame_url","frame")
            .containsEntry("current_video_result_id",812L).containsEntry("current_video_material_id",813L)
            .containsEntry("current_video_url","video");
        assertThat(jdbc.queryForMap("select * from storyboard_asset_reference where storyboard_id=98112")).isEqualTo(binding);
        assertThat(jdbc.queryForMap("select * from video_continuation_settings where storyboard_id=98112")).isEqualTo(frozen);
        assertThat(jdbc.queryForMap("select * from video_continuation_step where run_id=98140")).isEqualTo(step);
        assertThat(jdbc.queryForMap("select * from ai_video_task where id=98141")).isEqualTo(task);
        assertThat(jdbc.queryForMap("select first_frame_image_id,current_video_result_id,current_video_material_id from storyboard where id=?",result.id()).values())
            .containsOnlyNulls();
        assertThat(jdbc.queryForObject("select count(*) from video_continuation_settings where storyboard_id=?",Integer.class,result.id())).isZero();
    }

    @Test void replaysCompletedRequestAfterAnchorDeletion() {
        var first = service.insertStoryboard(98101L,98102L,request("AFTER"),"deleted-replay",null);
        jdbc.update("update storyboard set deleted_at=now() where id=98112");
        assertThat(service.insertStoryboard(98101L,98102L,request("AFTER"),"deleted-replay",null)).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from storyboard where project_id=98102",Integer.class)).isEqualTo(4);
    }

    @Test void persistsStructuredReferencesForCopiedContent() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var document = json.readTree("""
            {"version":2,"nodes":[
              {"type":"text","text":"Reference content"},
              {"type":"mention","mediaType":"IMAGE","sourceType":"MATERIAL","sourceId":501,"displayName":"Image"},
              {"type":"mention","mediaType":"VIDEO","sourceType":"MATERIAL","sourceId":502,"displayName":"Video"},
              {"type":"mention","mediaType":"AUDIO","sourceType":"MATERIAL","sourceId":503,"displayName":"Audio"}
            ]}
            """);
        var values = new SaveStoryboardRequest(1,null,null,null,"medium","Copied",null,null,null,null,null,null,5,
            null,"Reference content",document,"SUCCEEDED");
        var result = service.insertStoryboard(98101L,98102L,new InsertStoryboardRequest(98112L,"AFTER",values),"structured",null);
        var stored = json.readTree(jdbc.queryForObject("select prompt_document_json from storyboard where id=?",String.class,result.id()));
        assertThat(stored.path("version").asInt()).isEqualTo(2);
        assertThat(stored.path("nodes")).isEqualTo(document.path("nodes"));
        assertThat(stored.path("manuallyEdited").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select status from storyboard where id=?",String.class,result.id())).isEqualTo("DRAFT");
    }

    @Test void legacyCreationStillAppendsWithoutInsertionRequest() {
        service.createStoryboard(98101L,98102L,request("AFTER").values(),null);
        assertThat(jdbc.queryForList("select shot_no from storyboard where project_id=98102 order by shot_no",Integer.class))
            .containsExactly(1,2,3,4);
        assertThat(jdbc.queryForObject("select count(*) from storyboard_insertion_request where project_id=98102",Integer.class)).isZero();
    }

    @Test void rejectsInsertionDuringEpisodeGeneration() {
        jdbc.update("""
            insert into ai_execution_task(id,tenant_id,user_id,project_id,scene,capability,business_type,status,phase,
              client_idempotency_key,trace_id,created_at,updated_at)
            values(98130,98101,1,98102,'storyboard_breakdown','TEXT','SCRIPT_OPERATION','RUNNING','TEST','insert-test','insert-test',now(),now())
            """);
        jdbc.update("""
            insert into storyboard_generation_admission(tenant_id,project_id,episode_id,source_fingerprint,origin,execution_id,created_at,updated_at)
            values(98101,98102,98104,'insert-fp','MANUAL',98130,now(),now())
            """);
        assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,request("BEFORE"),"busy",null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class).hasMessageContaining("正在生成");
        assertThat(jdbc.queryForObject("select shot_no from storyboard where id=98113",Integer.class)).isEqualTo(3);
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void rollsBackShiftWhenCreationFails() {
        try {
            var invalid = new SaveStoryboardRequest(1,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,"DRAFT");
            assertThatThrownBy(()->service.insertStoryboard(98101L,98102L,
                new InsertStoryboardRequest(98112L,"BEFORE",invalid),"rollback",null)).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForList("select shot_no from storyboard where project_id=98102 order by shot_no",Integer.class))
                .containsExactly(1,2,3);
            assertThat(jdbc.queryForObject("select count(*) from storyboard_insertion_request where project_id=98102",Integer.class)).isZero();
        } finally {
            jdbc.update("delete from storyboard where project_id=98102");
            jdbc.update("delete from script_episode where project_id=98102");
            jdbc.update("delete from script where project_id=98102");
            jdbc.update("delete from project where id=98102");
        }
    }
}

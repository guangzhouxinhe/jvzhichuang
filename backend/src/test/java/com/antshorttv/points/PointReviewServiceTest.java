package com.antshorttv.points;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.antshorttv.ai.*;
import com.antshorttv.accounting.*;
import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.common.BusinessException;
import com.antshorttv.execution.*;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.rbac.RbacPermissionService;
import com.antshorttv.script.ScriptSettlementReviewService;
import com.antshorttv.security.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;

class PointReviewServiceTest {
    final DriverManagerDataSource db=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(db);
    final AiPointReservationMapper reservations=mock(AiPointReservationMapper.class);
    final AiPointLedgerMapper ledger=mock(AiPointLedgerMapper.class);
    final AiExecutionService executions=mock(AiExecutionService.class);
    final AiExecutionAccessService access=mock(AiExecutionAccessService.class);
    final CurrentPrincipal principal=mock(CurrentPrincipal.class);
    final TenantContextResolver tenants=mock(TenantContextResolver.class);
    final RbacPermissionService menus=mock(RbacPermissionService.class);
    final PlatformAuthorizationService platform=mock(PlatformAuthorizationService.class);
    final ScriptSettlementReviewService scripts=mock(ScriptSettlementReviewService.class);
    final AiPointReservationEntity r=new AiPointReservationEntity();
    final AiExecutionTaskEntity t=new AiExecutionTaskEntity();
    final PointAccountingService funds=new PointAccountingService(jdbc,ledger);
    final AiModelPointPriceComponentMapper prices=mock(AiModelPointPriceComponentMapper.class);
    final AiPointSettlementService points=new AiPointSettlementService(jdbc,null,null,reservations,ledger,funds,null,prices,new WorkbenchPointPolicy(jdbc));
    final PointReviewService service=new PointReviewService(jdbc,new TeamPointService(jdbc,tenants,funds),tenants,platform,access,executions,reservations,points,scripts,
        mock(VideoQueryRecoveryService.class),mock(AsyncImageCoordinator.class),mock(AiProviderConcurrencyLimiter.class),menus,principal,new DataSourceTransactionManager(db));
    final PointReviewController controller=new PointReviewController(service,jdbc,principal);
    final String pending="SETTLEMENT_REVIEW_REQUIRED";
    @BeforeEach void setup() throws Exception {
        jdbc.execute("create table auth_session(session_id varchar,user_id bigint,status varchar,expires_at timestamp,impersonated_user_id bigint,token_version bigint)");
        jdbc.execute("create table app_user(id bigint,status varchar,deleted_at timestamp,token_version bigint,nickname varchar)");
        jdbc.execute("insert into auth_session values('active',1,'ACTIVE',dateadd(day,1,now()),null,1)");
        jdbc.execute("insert into app_user values(1,'ACTIVE',null,1,'admin')");
        jdbc.execute("create table tenant(id bigint,status varchar,deleted_at timestamp)");
        jdbc.execute("insert into tenant values(10,'ACTIVE',null)");
        jdbc.execute("create table project(id bigint,tenant_id bigint,name varchar)");
        jdbc.execute("create table ai_execution_task(id bigint,tenant_id bigint,project_id bigint,scene varchar,capability varchar,created_at timestamp)");
        jdbc.execute("insert into ai_execution_task values(22,10,null,'free_creation_video','VIDEO',now()),(23,11,null,'free_creation_video','VIDEO',now())");
        jdbc.execute("create table ai_point_reservation(id bigint,tenant_id bigint,execution_id bigint,status varchar,scene varchar,business_type varchar,user_id bigint,reserved_points int,settled_points int,released_points int)");
        jdbc.execute("insert into ai_point_reservation values(50,10,22,'"+pending+"','free_creation_video','FREE_CREATION',1,12,2,1),(51,11,23,'"+pending+"','free_creation_video','FREE_CREATION',1,12,2,1)");
        jdbc.execute("create table point_ledger(tenant_id bigint,idempotency_key varchar)");
        jdbc.execute("create table free_creation(id bigint,tenant_id bigint,execution_id bigint,creator_id bigint,media_type varchar,model_id bigint)");
        jdbc.execute("create table ai_execution_attempt(id bigint,execution_id bigint,provider_contacted boolean,provider_request_id varchar,ai_call_log_id bigint,external_task_id varchar,status varchar)");
        jdbc.execute("create table ai_call_log(id bigint,tenant_id bigint,execution_id bigint,phase varchar,provider varchar,model varchar,status varchar,external_task_id varchar,created_at timestamp,prompt_tokens int,completion_tokens int,error_message varchar)");
        jdbc.execute("create table script_settlement_review_action(id bigint auto_increment,tenant_id bigint,reservation_id bigint,actor_id bigint,outcome varchar,reason varchar,created_at timestamp)");
        jdbc.execute("create table team_point_account(tenant_id bigint,balance decimal(20,8),reserved_balance decimal(20,8),trial_balance decimal(20,8),total_consumed decimal(20,8),total_released decimal(20,8),version int,updated_at timestamp)");
        jdbc.execute("insert into team_point_account values(10,100,9,0,2,1,0,now())");
        String migration=java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V244_2__point_review.sql"));
        jdbc.execute(migration.substring(migration.indexOf("create table point_review_start")));
        jdbc.execute(java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V244_3__point_review_evidence.sql")));
        jdbc.execute("alter table ai_execution_task add status varchar default 'TIMED_OUT'");
        jdbc.execute("alter table ai_point_reservation add created_at timestamp default now()");
        when(principal.require()).thenReturn(new AuthenticatedUser(1L,"","active",LocalDateTime.now().plusHours(1)));
        var owner=new TenantContext(1L,10L,8L,"OWNER");
        when(tenants.requireActiveMember(10L)).thenReturn(owner);
        when(menus.permissionCodes(owner)).thenReturn(Set.of("MENU:PRODUCTION_TASKS"));
        when(platform.hasPermission(1L,"PLATFORM_POINT_REVIEW")).thenReturn(true);
        when(scripts.canReview()).thenReturn(true);
        r.id=50L;t.id=r.executionId=22L;t.tenantId=r.tenantId=10L;t.businessType=r.businessType="FREE_CREATION";
        t.businessId=r.businessId=3L;t.executionVersion=r.executionVersion=1;t.userId=r.userId=1L;t.scene=r.scene="free_creation_video";
        t.status="TIMED_OUT";t.capability="VIDEO";r.status=t.pointSettlementStatus=pending;
        r.reservedPoints=new BigDecimal("12");r.settledPoints=new BigDecimal("2");r.releasedPoints=BigDecimal.ONE;
        t.reservedPoints=r.reservedPoints;t.settledPoints=r.settledPoints;t.releasedPoints=r.releasedPoints;
        r.trialReservedPoints=new BigDecimal("4");r.trialSettledPoints=BigDecimal.ZERO;
        when(access.requireView(10L,22L)).thenReturn(t);
        when(executions.requireTask(22L)).thenReturn(t);when(executions.requireTaskForUpdate(22L)).thenReturn(t);
        when(reservations.selectByExecutionId(22L)).thenReturn(r);when(reservations.selectByIdForUpdate(50L)).thenReturn(r);when(reservations.selectById(50L)).thenReturn(r);
    }
    PointReviewService.Decision decision(String revision,String action,String evidence,String amount) {
        return new PointReviewService.Decision(revision,action,"人工核对",evidence,new BigDecimal(amount));
    }
    @Test void imageAutoSettlementRequiresRealUsageLinkedToTheOriginalTaskAndModel() {
        t.businessType=r.businessType="AI_IMAGE_TASK";t.capability="IMAGE";t.scene=r.scene="ai_image_generate";
        t.projectId=11L;t.resolvedModelId=2L;t.resultId=88L;t.status="SUCCEEDED";t.usageCostStatus="PRICED";
        t.pointPriceVersionId=r.pointPriceVersionId=23L;t.discountRate=r.discountRate=BigDecimal.ONE;r.dimensionsJson="{}";
        var component=new AiModelPointPriceComponentEntity();component.metric="IMAGE";
        component.unitSize=BigDecimal.ONE;component.pointRate=BigDecimal.TEN;component.dimensionsJson="{}";
        when(prices.selectByVersion(23L)).thenReturn(List.of(component));
        jdbc.update("update point_review_start set first_reservation_id=1");
        jdbc.update("alter table ai_execution_task add (resolved_model_id bigint,requested_model_id bigint)");
        jdbc.update("update ai_execution_task set resolved_model_id=2,scene='ai_image_generate',capability='IMAGE',project_id=11 where id=22");
        jdbc.execute("create table ai_image_task(id bigint,tenant_id bigint,execution_id bigint,created_by bigint,project_id bigint,deleted_at timestamp,model_id bigint,task_type varchar)");
        jdbc.update("insert into ai_image_task values(3,10,22,1,11,null,2,'CHARACTER')");
        jdbc.execute("alter table ai_execution_attempt add execution_version int");
        jdbc.execute("insert into ai_execution_attempt(id,execution_id,execution_version,status) values(77,22,1,'SUCCEEDED')");
        jdbc.execute("alter table ai_call_log add (attempt_id bigint,model_id bigint,execution_version int,business_outcome varchar,transport_outcome varchar,user_id bigint,task_id bigint,service_type varchar,business_scene varchar,provider_id bigint)");
        jdbc.execute("insert into ai_call_log(id,tenant_id,execution_id,status,model_id,execution_version,business_outcome,transport_outcome,user_id,task_id,service_type,business_scene,attempt_id) values(66,10,22,'SUCCESS',2,1,'SUCCEEDED','SUCCEEDED',1,3,'IMAGE','CHARACTER',77)");
        jdbc.execute("create table ai_async_image_task(task_id varchar,call_log_id bigint,attempt_id bigint,execution_id bigint,model_id bigint,provider_id bigint,provider_code varchar,expires_at timestamp,status varchar)");
        jdbc.execute("create table ai_usage_line(id bigint,tenant_id bigint,execution_id bigint,attempt_id bigint,ai_call_log_id bigint,metric varchar,quantity decimal,source varchar,model_id bigint,adjustment_of_usage_line_id bigint)");
        jdbc.execute("insert into ai_usage_line values(1,10,22,77,66,'IMAGE',1,'RESULT_MEASURED',2,null)");
        var v=service.automaticPreview(10,22);
        assertThat(v.action()).isEqualTo("SETTLE");
        assertThat(v.charge()).isEqualByComparingTo("8");
        jdbc.update("update ai_usage_line set model_id=3");
        assertThat(service.automaticPreview(10,22).action()).isEqualTo("MANUAL");
        assertThatThrownBy(()->service.process(10,22,decision(v.revision(),"SETTLE","","0"),null,"auto-50-5m")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }
    @Test void originalRateAndDiscountAreCumulativeAndMissingUsageIsNotFree() {
        var component=new AiModelPointPriceComponentEntity();component.metric="IMAGE";
        component.unitSize=BigDecimal.ONE;component.pointRate=BigDecimal.TEN;component.dimensionsJson="{}";
        r.pointPriceVersionId=23L;r.discountRate=new BigDecimal("0.5");r.dimensionsJson="{}";
        when(prices.selectByVersion(23L)).thenReturn(List.of(component));
        assertThat(points.reviewCharge(r,Map.of(AiUsageMetric.CALL,BigDecimal.ONE))).isNull();
        assertThat(points.reviewCharge(r,Map.of(AiUsageMetric.IMAGE,BigDecimal.ONE))).isEqualByComparingTo("3");
    }
    @Test void rollbackBothFundsAndAuditIfLedgerFails() {
        var v=service.preview(10,22);
        when(ledger.insert(any(AiPointLedgerEntity.class))).thenThrow(new IllegalStateException("test"));
        assertThatThrownBy(()->service.decide(10,22,decision(v.revision(),"WAIVE","bill","0"))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select reserved_balance from team_point_account",BigDecimal.class)).isEqualByComparingTo("9");
        assertThat(jdbc.queryForObject("select count(*) from script_settlement_review_action",Integer.class)).isZero();
    }
    @Test void completeManualOverridePreventsAnyFutureAutomaticAction() {
        jdbc.update("update point_review_start set first_reservation_id=1");
        var v=service.automaticPreview(10,22);
        service.decide(10,22,decision(v.revision(),"DEFER","","0"));
        assertThatThrownBy(()->service.automaticPreview(10,22)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }
    @Test void incrementalChargeAndTrialReturnCannotBeRepeated() {
        var v=service.preview(10,22);
        assertThat(v.action()).isEqualTo("MANUAL");
        var d=decision(v.revision(),"CHARGE","账单123","3.5");
        assertThat(service.decide(10,22,d)).isEqualTo("MANUAL_SETTLED");
        assertThat(r.settledPoints).isEqualByComparingTo("5.5");
        assertThat(r.releasedPoints).isEqualByComparingTo("6.5");
        assertThat(jdbc.queryForObject("select balance from team_point_account",BigDecimal.class)).isEqualByComparingTo("105.5");
        assertThat(jdbc.queryForObject("select trial_balance from team_point_account",BigDecimal.class)).isEqualByComparingTo("0.5");
        assertThat(jdbc.queryForObject("select reserved_balance from team_point_account",BigDecimal.class)).isZero();
        assertThatThrownBy(()->service.decide(10,22,d)).isInstanceOf(BusinessException.class);
        verify(ledger,times(2)).insert(any(AiPointLedgerEntity.class));
        assertThat(jdbc.queryForObject("select reason from script_settlement_review_action",String.class)).contains("账单123","本次扣 3.5","解冻 5.5");
    }
    @Test void refusesUnprovenReleaseOverchargeAndStaleEvidence() {
        var v=service.preview(10,22);
        for(var d:List.of(decision(v.revision(),"RELEASE","","0"),decision(v.revision(),"WAIVE"," ","0"),decision(v.revision(),"CHARGE","abc","9.01")))
            assertThatThrownBy(()->service.decide(10,22,d)).isInstanceOf(BusinessException.class);
        jdbc.update("insert into ai_call_log(id,tenant_id,execution_id,status) values(1,10,22,'FAILED')");
        assertThatThrownBy(()->service.decide(10,22,decision(v.revision(),"ABSORB","abc","0"))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
        assertThat(jdbc.queryForObject("select reserved_balance from team_point_account",BigDecimal.class)).isEqualByComparingTo("9");
    }
    PointReviewController.Batch manual(String action,String proof) {
        var view=service.preview(10,22);
        return new PointReviewController.Batch(List.of(new PointReviewController.Item(22,view.revision(),action)),"同批核账",proof);
    }
    @Test void absorbReleasesOnlyRemainingOnceWithTraceableBatch() {
        var batch=manual("ABSORB",null);
        var id=controller.submit(10,batch).data();
        var second=controller.submit(10,batch).data();
        new PointReviewWorker(jdbc,service).poll();
        assertThat(controller.progress(10,id).data().get(0).message()).isEqualTo("ABSORBED");
        assertThat(controller.progress(10,second).data().get(0).status()).isEqualTo("SKIPPED");
        assertThat(jdbc.queryForObject("select reason from script_settlement_review_action where tenant_id=10 and actor_id=1",String.class))
            .contains(id,"同批核账","已扣 2","解冻 9");
        assertThat(r.settledPoints).isEqualByComparingTo("2");
        verify(ledger).insert(any(AiPointLedgerEntity.class));
    }
    @Test void waiveNeedsRealReferenceAndNoBatchChargeOrAutomatedOverride() {
        for (var batch:List.of(manual("WAIVE"," "),manual("CHARGE","bill"),manual("WAIVE","x".repeat(301))))
            assertThatThrownBy(()->controller.submit(10,batch)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.process(10,22,decision(service.preview(10,22).revision(),"ABSORB",null,"0"),null,"auto"))
            .isInstanceOf(BusinessException.class);
        var id=controller.submit(10,manual("WAIVE","bill-993")).data();
        new PointReviewWorker(jdbc,service).poll();
        assertThat(controller.progress(10,id).data().get(0).message()).isEqualTo("WAIVED");
        assertThat(jdbc.queryForObject("select reason from script_settlement_review_action",String.class)).contains("凭证：bill-993");
    }
    @Test void manualBatchRechecksHistoryAndProjectBeforeActing() {
        var worker=new PointReviewWorker(jdbc,service);
        var id=controller.submit(10,manual("DEFER",null)).data();
        var stale=controller.submit(10,manual("ABSORB",null)).data();
        worker.poll();
        assertThat(controller.progress(10,id).data().get(0).message()).isEqualTo("DEFERRED");
        assertThat(controller.progress(10,stale).data().get(0).status()).isEqualTo("SKIPPED");
        t.settledPoints=BigDecimal.ZERO;
        assertThatThrownBy(()->controller.submit(10,manual("ABSORB",null))).isInstanceOf(BusinessException.class);
        t.settledPoints=r.settledPoints;
        var denied=controller.submit(10,manual("ABSORB",null)).data();
        when(access.requireView(10L,22L)).thenThrow(PointReviewService.invalid());
        worker.poll();
        assertThat(controller.progress(10,denied).data().get(0).status()).isEqualTo("SKIPPED");
        verifyNoInteractions(ledger);
    }
    @Test void historyAndTenantBoundaries() {
        assertThatThrownBy(()->service.automaticPreview(10,22)).isInstanceOf(BusinessException.class);
        var rows=controller.preview(10,new PointReviewController.Filter(true,null,null,null,null,null)).data();
        assertThat(rows).extracting(PointReviewController.Row::execution).containsExactly(22L);
        assertThatThrownBy(()->controller.submit(10,new PointReviewController.Batch(List.of(new PointReviewController.Item(23,rows.get(0).revision(),"RELEASE")),"test",null))).isInstanceOf(BusinessException.class);
        r.tenantId=11L;
        assertThatThrownBy(()->service.preview(10,22)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }
    @Test void backgroundWorkRequiresAnActiveSessionAndOnlyExecutesVerifiedActions() {
        var v=service.preview(10,22);
        var batch=new PointReviewController.Batch(List.of(new PointReviewController.Item(22,v.revision(),"RELEASE")),"test",null);
        var id=controller.submit(10,batch).data();
        var worker=new PointReviewWorker(jdbc,service);
        worker.poll();
        assertThat(controller.progress(10,id).data().get(0).status()).isEqualTo("SKIPPED");
        controller.submit(10,batch);
        jdbc.update("update auth_session set status='REVOKED'");
        worker.poll();
        assertThat(jdbc.queryForObject("select count(*) from point_review_job where status='SKIPPED' and session_id is null",Integer.class)).isEqualTo(2);
        assertThatThrownBy(()->service.preview(10,22)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }
}

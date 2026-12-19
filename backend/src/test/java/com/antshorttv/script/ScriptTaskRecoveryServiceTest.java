package com.antshorttv.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.common.BusinessException;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.security.CurrentPrincipal;
import com.antshorttv.security.TenantContext;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ScriptTaskRecoveryServiceTest {
    private final TenantContext owner = new TenantContext(40L,7L,70L,"OWNER");
    private final CurrentPrincipal principal = mock(CurrentPrincipal.class);
    private JdbcTemplate jdbc;
    private ScriptTaskRecoveryService service;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:recovery_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        AssetNormalizationTestSchema.dispatchScope(jdbc);
        jdbc.execute("create table app_user (id bigint primary key,nickname varchar(64))");
        jdbc.execute("create table script_analysis_task (id bigint,tenant_id bigint,project_id bigint,script_id bigint,script_version_id bigint,execution_id bigint,status varchar(32),overall_progress int,current_stage varchar(64))");
        jdbc.execute("create table script_asset_normalization_snapshot (id bigint,tenant_id bigint,project_id bigint,script_id bigint,script_version_id bigint,status varchar(32))");
        jdbc.execute("create table script_asset_extraction_owner (tenant_id bigint,project_id bigint,script_id bigint,execution_id bigint)");
        jdbc.execute("create table ai_execution_task (id bigint,tenant_id bigint,status varchar(32))");
        jdbc.execute("create table episode_auto_storyboard_event (tenant_id bigint,project_id bigint,script_id bigint,episode_id bigint,episode_key varchar(128),source_fingerprint varchar(128),policy_version varchar(32),status varchar(32),execution_id bigint,next_attempt_at timestamp)");
        jdbc.update("insert into app_user values (40,'管理员')");
        jdbc.update("insert into script_analysis_task values (20,7,8,9,90,90,'COMPLETED',100,'EPISODE_ASSETS')");
        jdbc.update("insert into script_asset_normalization_snapshot values (1,7,8,9,90,'SUCCEEDED')");
        jdbc.update("insert into ai_execution_task values (90,7,'SUCCEEDED'),(99,7,'FAILED')");
        jdbc.update("insert into script_episode values (11,7,8,9,90,'episode-2','fp2','ACTIVE',null,2)");
        jdbc.update("insert into episode_auto_storyboard_event values (7,8,9,10,'episode-1','fp','AUTO_STORYBOARD_V1','PENDING',null,null),(7,8,9,11,'episode-2','fp2','AUTO_STORYBOARD_V1','DISPATCHED',99,null)");
        when(principal.get()).thenReturn(Optional.of(new AuthenticatedUser(40L,"","",LocalDateTime.now().plusHours(1))));
        service = new ScriptTaskRecoveryService(jdbc, mock(ScriptSettlementReviewService.class),
            principal, mock(PlatformAuthorizationService.class));
    }

    @Test
    void completedAnalysisCanHaveBothUnsentEpisodesAndFailedGeneration() {
        var recovery = service.describe(owner, 20L);
        assertThat(recovery.analysis().normalizationStatus()).isEqualTo("SUCCEEDED");
        assertThat(recovery.dispatch().status()).isEqualTo("PENDING");
        assertThat(recovery.dispatch().pending()).isEqualTo(1);
        assertThat(recovery.dispatch().dispatched()).isEqualTo(1);
        assertThat(recovery.dispatch().generationFailed()).isEqualTo(1);
        assertThat(service.describe(new TenantContext(40L,77L,70L,"OWNER"), 20L)).isNull();
    }

    @Test
    void pauseAndResumeAreAuditedAndStaleControlsCannotChangeAnotherVersion() {
        service.control(owner,20,90,0,true,"暂停检查");
        service.control(owner,20,90,0,true,"重复点击");
        var paused = service.describe(owner,20).dispatch();
        assertThat(paused.status()).isEqualTo("PAUSED");
        assertThat(paused.operator()).isEqualTo("管理员");
        assertThat(paused.reason()).isEqualTo("暂停检查");
        assertThatThrownBy(() -> service.control(owner,20,90,0,false,"过期请求")).isInstanceOf(BusinessException.class);
        service.control(owner,20,90,paused.controlRevision(),false,"恢复");
        assertThat(service.describe(owner,20).dispatch().status()).isEqualTo("PENDING");
        jdbc.update("update script set current_version_id=91 where id=9");
        assertThatThrownBy(() -> service.control(owner,20,90,paused.controlRevision(),true,"旧剧本")).isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForObject("select count(*) from script_storyboard_dispatch_control", Long.class)).isEqualTo(2);
    }
}

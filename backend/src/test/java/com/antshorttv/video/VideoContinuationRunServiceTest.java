package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {"ai.video-continuation.enabled=true", "ai.video-continuation.run-initial-delay-ms=3600000"})
class VideoContinuationRunServiceTest {
    @Autowired VideoContinuationRunService service;
    @Autowired VideoContinuationRunWorker worker;
    @Autowired VideoContinuationRunRepository runs;
    @Autowired JdbcTemplate jdbc;
    @MockBean AiVideoTaskService tasks;
    @MockBean com.antshorttv.storage.ObjectStorageService storage;
    @MockBean VideoContinuationSourceService sources;
    @MockBean com.antshorttv.security.TenantContextResolver tenants;
    @MockBean com.antshorttv.rbac.ProjectPermissionGuard permissions;
    @MockBean com.antshorttv.points.AiPointEstimateCalculator pricing;

    @BeforeEach
    void seed() {
        when(tenants.requireActiveMember(95001L)).thenReturn(
            new com.antshorttv.security.TenantContext(99L, 95001L, 1L, "OWNER"));
        for (int episode = 1; episode <= 2; episode++) {
            for (int shot = 1; shot <= 2; shot++) {
                long id = 95000 + episode * 10 + shot;
                jdbc.update("""
                    insert into storyboard (id,tenant_id,project_id,episode_no,shot_no,visual_description,
                        status,created_by,created_at,updated_at)
                    values (?,95001,95002,?,?,'test','DRAFT',99,now(),now())
                    """, id, episode, shot);
            }
        }
    }

    @Test
    void freezesAllRequestsInEpisodeOrderAndRejectsIncompleteInputWithoutCreatingRun() {
        var json = new ObjectMapper();
        when(tasks.freezeContinuation(eq(95001L), eq(95002L), any())).thenAnswer(call -> {
            CreateAiVideoTaskRequest request = call.getArgument(2);
            return json.createObjectNode().put("compiled", request.prompt());
        });
        var choices = List.of(choice(95012), choice(95011));
        when(tasks.pointEstimateFrozenContinuation(eq(95001L), eq(95002L), any(), any()))
            .thenReturn(new com.antshorttv.points.AiPointEstimatePlan("Video", 99L,
                java.util.Map.of(com.antshorttv.accounting.AiUsageMetric.CALL, BigDecimal.ONE), java.util.Map.of(), true));
        when(pricing.calculate(eq(95001L), any(), any())).thenReturn(
            new com.antshorttv.points.AiPointEstimateCalculator.Line("Video", 99L, 1L, new BigDecimal("3"), true, false));
        var preview = service.preview(95001L, 95002L, 1, choices, List.of(request(95012), request(95011)));
        assertThat(preview.totalPoints()).isEqualByComparingTo("6");
        assertThat(preview.sufficient()).isFalse();
        assertThat(preview.steps()).extracting(VideoContinuationRunService.PreviewStep::storyboardId)
            .containsExactly(95011L, 95012L);
        assertThat(runs.active(95001, 95002, 1)).isNull();
        assertThatThrownBy(() -> service.start(95001L, 95002L, 1, BigDecimal.TEN,
            choices, List.of(request(95011)))).isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(runs.active(95001, 95002, 1)).isNull();
        long id = service.start(95001L, 95002L, 1, BigDecimal.TEN, choices,
            List.of(request(95012), request(95011)));
        var steps = runs.steps(95001, 95002, id);
        assertThat(steps).extracting(VideoContinuationRunRepository.Step::storyboardId).containsExactly(95011L, 95012L);
        assertThat(steps).extracting(VideoContinuationRunRepository.Step::snapshotJson)
            .containsExactly("{\"compiled\":\"shot95011\"}", "{\"compiled\":\"shot95012\"}");
        assertThat(jdbc.queryForObject("select created_by from video_continuation_run where id=?", Long.class, id)).isEqualTo(99L);
        var status = service.status(95001L, 95002L, id);
        assertThat(status.status()).isEqualTo("PENDING");
        assertThat(status.budgetLimit()).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(status.reservedPoints()).isZero();
        assertThat(status.steps()).hasSize(2);
        assertThat(service.latest(95001L, 95002L, 1).id()).isEqualTo(id);
        assertThat(service.latest(95001L, 95002L, 2)).isNull();
        assertThat(service.latest(95001L, 95999L, 1)).isNull();
        assertThatThrownBy(() -> service.latest(95001L, 95002L, 0))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThatThrownBy(() -> service.status(95001L, 95999L, id))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(service.control(95001L, 95002L, id, VideoContinuationRunService.Action.PAUSE).status()).isEqualTo("PAUSED");
        when(tenants.requireActiveMember(95001L)).thenReturn(
            new com.antshorttv.security.TenantContext(100L, 95001L, 1L, "OWNER"));
        assertThat(service.status(95001L, 95002L, id).canGenerate()).isFalse();
        assertThat(service.status(95001L, 95002L, id).canEdit()).isTrue();
        assertThatThrownBy(() -> service.control(95001L, 95002L, id, VideoContinuationRunService.Action.RESUME))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        when(tenants.requireActiveMember(95001L)).thenReturn(
            new com.antshorttv.security.TenantContext(99L, 95001L, 1L, "OWNER"));
        assertThat(service.control(95001L, 95002L, id, VideoContinuationRunService.Action.RESUME).status()).isEqualTo("PENDING");
        when(permissions.require(95001L, 95002L, "AI_VIDEO_TASK:VIEW"))
            .thenThrow(new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.FORBIDDEN, "Revoked"));
        assertThatThrownBy(() -> service.status(95001L, 95002L, id))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        reset(permissions);
        jdbc.update("update video_continuation_run set status='PAUSED' where id=?", id);
        jdbc.update("update video_continuation_step set status='RESULT_CONFLICT',result_id=95301 where run_id=? and storyboard_id=95011", id);
        jdbc.update("update storyboard set current_video_result_id=95302 where id=95011");
        assertThat(service.status(95001L, 95002L, id).steps().get(0).currentSelectedResultId()).isEqualTo(95302L);
        when(sources.requireResult(95001L, 95002L, 95011L, 95301L)).thenReturn(
            new VideoContinuationSourceService.Source(95301L, 95011L, 1,
                "materials/95001/95002/candidate.mp4", BigDecimal.TEN, false));
        assertThat(service.conflictPreview(95001L, 95002L, id, 95011L, 95301L))
            .isEqualTo("/materials/95001/95002/candidate.mp4");
        assertThatThrownBy(() -> service.conflictPreview(95001L, 95002L, id, 95011L, 95300L))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThatThrownBy(() -> service.conflictPreview(95001L, 95999L, id, 95011L, 95301L))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThatThrownBy(() -> service.resolveConflict(95001L, 95002L, id, 95011, 95300L, false))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(service.resolveConflict(95001L, 95002L, id, 95011, 95302L, false).status()).isEqualTo("PAUSED");
        assertThat(runs.steps(95001, 95002, id).get(0).resultId()).isEqualTo(95302L);
        assertThat(runs.steps(95001, 95002, id).get(0).status()).isEqualTo("REUSED");
        when(tasks.freezeContinuation(95001L, 95002L, request(95022)))
            .thenThrow(new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.VALIDATION_ERROR,
                "Second shot cannot be frozen"));
        assertThatThrownBy(() -> service.start(95001L, 95002L, 2, BigDecimal.TEN,
            List.of(choice(95021), choice(95022)), List.of(request(95021), request(95022))))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(runs.active(95001, 95002, 2)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from video_continuation_step where storyboard_id in (95021,95022)",
            Integer.class)).isZero();
        long pending = runs.create(95001, 95002, 2, 99, BigDecimal.TEN, List.of(
            new VideoContinuationRunRepository.Shot(95022, 95021L, null, false, true, null, "{}", 95121L)),
            java.time.LocalDateTime.now());
        runs.claim(95001, 95002, pending, "worker", java.time.LocalDateTime.now());
        var preparationStarted = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusSeconds(1);
        assertThat(service.submit(95001L, 95002L, pending, 95022, "worker")).isNull();
        assertThat(jdbc.queryForObject("select created_at from video_tail_preparation where storyboard_id=95022",
            java.sql.Timestamp.class).toLocalDateTime()).isBetween(preparationStarted,
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(1));
        assertThat(runs.steps(95001, 95002, pending).get(0).status()).isEqualTo("WAITING");
        assertThat(jdbc.queryForObject("select count(*) from video_tail_preparation where storyboard_id=95022", Integer.class))
            .isEqualTo(1);
        runs.claim(95001, 95002, pending, "worker2", java.time.LocalDateTime.now());
        assertThat(service.submit(95001L, 95002L, pending, 95022, "worker2")).isNull();
        assertThat(jdbc.queryForObject("select count(*) from video_tail_preparation where storyboard_id=95022", Integer.class))
            .isEqualTo(1);
        jdbc.update("update video_tail_preparation set status='FAILED' where storyboard_id=95022");
        runs.claim(95001, 95002, pending, "worker3", java.time.LocalDateTime.now());
        assertThat(service.submit(95001L, 95002L, pending, 95022, "worker3")).isNull();
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, pending))
            .isEqualTo("PAUSED");
        verify(tasks, never()).createFrozenContinuation(any(), any(), any(), any());
        assertThat(service.status(95001L, 95002L, pending).steps().get(0).preparationFailed()).isTrue();
        assertThat(service.retryPreparation(95001L, 95002L, pending, 95022L).status()).isEqualTo("PENDING");
        var previousSecurity = org.springframework.security.core.context.SecurityContextHolder.getContext();
        worker.process(pending);
        assertThat(org.springframework.security.core.context.SecurityContextHolder.getContext()).isSameAs(previousSecurity);
        assertThat(runs.steps(95001, 95002, pending).get(0).status()).isEqualTo("WAITING");
        verify(permissions, atLeastOnce()).require(95001L, 95002L, "AI_VIDEO_TASK:CREATE");
        doThrow(new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.FORBIDDEN, "Revoked"))
            .when(permissions).require(95001L, 95002L, "AI_VIDEO_TASK:CREATE");
        worker.process(pending);
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, pending)).isEqualTo("PAUSED");
        assertThat(org.springframework.security.core.context.SecurityContextHolder.getContext()).isSameAs(previousSecurity);
        runs.cancel(95001, 95002, pending, java.time.LocalDateTime.now());
        for (String outcome : List.of("SUCCEEDED", "FAILED")) {
            long taskId = "SUCCEEDED".equals(outcome) ? 95201L : 95202L;
            jdbc.update("""
                insert into ai_video_task (id,tenant_id,project_id,storyboard_id,provider_code,model,
                    prompt,duration_seconds,aspect_ratio,status,created_by,created_at,updated_at)
                values (?,95001,95002,95021,'mock','mock','test',5,'16:9',?,99,now(),now())
                """, taskId, outcome);
            if ("SUCCEEDED".equals(outcome)) jdbc.update("""
                insert into ai_video_result (id,tenant_id,project_id,task_id,storyboard_id,video_url,
                    storage_path,duration_seconds,is_selected,status,created_at,updated_at)
                values (?,95001,95002,?,95021,'/video','materials/95001/95002/videos/result.mp4',5,false,'ACTIVE',now(),now())
                """, taskId, taskId);
            long canceled = runs.create(95001, 95002, 2, 99, BigDecimal.TEN, List.of(
                new VideoContinuationRunRepository.Shot(95021, null, null, true, false, null, "{}", null),
                new VideoContinuationRunRepository.Shot(95022, 95021L, null, false, false, null, "{}", null)),
                java.time.LocalDateTime.now());
            jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=? where run_id=? and storyboard_id=95021",
                taskId, canceled);
            runs.cancel(95001, 95002, canceled, java.time.LocalDateTime.now());
            worker.process(canceled);
            assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, canceled))
                .isEqualTo("CANCELED");
            assertThat(runs.active(95001, 95002, 2)).isNull();
            assertThat(runs.steps(95001, 95002, canceled)).extracting(VideoContinuationRunRepository.Step::status)
                .containsExactly(outcome, "CANCELED");
            assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=95021", Long.class)).isNull();
            assertThat(org.springframework.security.core.context.SecurityContextHolder.getContext()).isSameAs(previousSecurity);
        }
        verify(tasks, never()).createFrozenContinuation(any(), any(), any(), any());
        reset(permissions);
        long retryRun = runs.create(95001, 95002, 2, 99, BigDecimal.TEN, List.of(
            new VideoContinuationRunRepository.Shot(95021, null, null, true, false, null, "{}", null)),
            java.time.LocalDateTime.now());
        jdbc.update("update video_continuation_run set status='PAUSED' where id=?", retryRun);
        jdbc.update("update video_continuation_step set status='FAILED',task_id=95202,reserved_points=3 where run_id=?", retryRun);
        jdbc.update("update ai_video_task set external_status='SUBMIT_UNKNOWN' where id=95202");
        assertThatThrownBy(() -> service.retry(95001L, 95002L, retryRun, 95021L, 95202L))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        jdbc.update("update ai_video_task set external_status=null where id=95202");
        assertThat(service.retry(95001L, 95002L, retryRun, 95021L, 95202L).status()).isEqualTo("PENDING");
        assertThat(service.status(95001L, 95002L, retryRun).reservedPoints()).isEqualByComparingTo("3");
        assertThat(service.status(95001L, 95002L, retryRun).steps().get(0).attempts())
            .extracting(VideoContinuationRunService.Attempt::taskId).containsExactly(95202L);
        assertThat(jdbc.queryForObject("select task_id from video_continuation_attempt where run_id=?", Long.class, retryRun))
            .isEqualTo(95202L);
        assertThat(runs.steps(95001, 95002, retryRun).get(0).status()).isEqualTo("WAITING");
        assertThatThrownBy(() -> service.retry(95001L, 95002L, retryRun, 95021L, 95202L))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    private VideoContinuationSequenceService.Choice choice(long id) {
        return new VideoContinuationSequenceService.Choice(id, true, true, false, null);
    }

    private CreateAiVideoTaskRequest request(long id) {
        return new CreateAiVideoTaskRequest(id, 99L, "shot" + id, null, null, null, null, null,
            5, "9:16", "720p", false, false, null, null, null, true, false);
    }
}

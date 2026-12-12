package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;

import com.antshorttv.common.BusinessException;
import com.antshorttv.storage.ObjectStorageKeyFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class VideoContinuationSourceServiceTest {
    @Autowired JdbcTemplate jdbc;
    VideoContinuationSourceService service;
    @Autowired VideoContinuationRunRepository runs;

    @BeforeEach
    void seed() {
        service = new VideoContinuationSourceService(jdbc, new ObjectStorageKeyFactory());
        for (long[] shot : new long[][]{{94101, 1, 2}, {94102, 1, 8}, {94103, 1, 20}, {94104, 2, 8}}) {
            jdbc.update("""
                insert into storyboard (id,tenant_id,project_id,episode_no,shot_no,visual_description,
                    status,created_by,created_at,updated_at)
                values (?,94001,94002,?,?,'test','DRAFT',99,now(),now())
                """, shot[0], shot[1], shot[2]);
            jdbc.update("""
                insert into ai_video_task (id,tenant_id,project_id,storyboard_id,provider_code,model,
                    prompt,duration_seconds,aspect_ratio,status,created_by,created_at,updated_at)
                values (?,94001,94002,?,'mock','mock','test',5,'16:9','SUCCEEDED',99,now(),now())
                """, shot[0], shot[0]);
            jdbc.update("""
                insert into ai_video_result (id,tenant_id,project_id,task_id,storyboard_id,video_url,
                    storage_path,duration_seconds,is_selected,status,created_at,updated_at)
                values (?,94001,94002,?,?,'/video',?,5,false,'ACTIVE',now(),now())
                """, shot[0], shot[0], shot[0], "materials/94001/94002/videos/" + shot[0] + ".mp4");
        }
        jdbc.update("update storyboard set current_video_result_id=94102 where id=94102");
    }

    @Test
    void conflictResolutionRequiresCurrentSelectionConfirmationAndKeepsChosenDependency() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001, 94002, 1, 99, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94102L, null, null, true, false, null, "{}", null),
            new VideoContinuationRunRepository.Shot(94103L, 94102L, null, false, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=94102 where run_id=? and storyboard_id=94102", run);
        runs.reconcile(94001, 94002, run, 94102, 94102, now);
        assertThat(runs.resolveConflict(94001, 94002, run, 94102, null, false, now)).isFalse();
        assertThat(runs.resolveConflict(94999, 94002, run, 94102, 94102L, false, now)).isFalse();
        assertThat(runs.resolveConflict(94001, 94002, run, 94102, 94102L, false, now)).isTrue();
        assertThat(runs.steps(94001, 94002, run).get(0).status()).isEqualTo("REUSED");
        assertThat(runs.bindPredecessor(94001, 94002, run, 94103)).isFalse();
        assertThat(runs.resume(94001, 94002, run, now)).isTrue();
        assertThat(runs.bindPredecessor(94001, 94002, run, 94103)).isTrue();
        assertThat(runs.steps(94001, 94002, run).get(1).sourceResultId()).isEqualTo(94102L);
    }

    @Test
    void acceptingCandidateAfterConflictBindsOnlyConfirmedSelectionAndStaysPaused() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001, 94002, 1, 99, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94101L, null, null, true, false, 999L, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=94101 where run_id=?", run);
        runs.reconcile(94001, 94002, run, 94101, 94101, now);
        assertThat(runs.resolveConflict(94001, 94002, run, 94101, null, true, now)).isTrue();
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=94101", Long.class)).isEqualTo(94101L);
        assertThat(runs.steps(94001, 94002, run).get(0).status()).isEqualTo("SUCCEEDED");
        assertThat(runs.active(94001, 94002, 1)).isNull();
    }

    @Test
    void confirmedUnknownSuccessWaitsForResumeAndCanFinishCancellation() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001, 94002, 1, 99, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94101L, null, null, true, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMIT_UNKNOWN',task_id=94101 where run_id=?", run);
        runs.pause(94001, 94002, run, now);
        assertThat(runs.reconcile(94001, 94002, run, 94101, 94101, now)).isFalse();
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=94101", Long.class)).isNull();
        runs.resume(94001, 94002, run, now);
        assertThat(runs.reconcile(94001, 94002, run, 94101, 94101, now)).isTrue();
        assertThat(runs.active(94001, 94002, 1)).isNull();

        long canceled = runs.create(94001, 94002, 1, 99, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94103L, null, null, true, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMIT_UNKNOWN',task_id=94103 where run_id=?", canceled);
        runs.cancel(94001, 94002, canceled, now);
        assertThat(runs.reconcile(94001, 94002, canceled, 94103, 94103, now)).isTrue();
        assertThat(runs.active(94001, 94002, 1)).isNull();
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=94103", Long.class)).isNull();
    }

    @Test
    void unknownSubmissionCannotBeRecycledAsFailedOrReleasedOnCancel() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001, 94002, 1, 99, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94101L, null, null, true, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=94101 where run_id=?", run);
        jdbc.update("update ai_video_task set status='FAILED',external_status='SUBMIT_UNKNOWN' where id=94101");
        assertThat(runs.reconcileFailure(94001, 94002, run, 94101, now)).isTrue();
        assertThat(runs.steps(94001, 94002, run).get(0).status()).isEqualTo("SUBMIT_UNKNOWN");
        runs.cancel(94001, 94002, run, now);
        assertThat(runs.active(94001, 94002, 1)).isEqualTo(run);
        jdbc.update("update ai_video_task set external_status='FAILED' where id=94101");
        assertThat(runs.reconcileFailure(94001, 94002, run, 94101, now)).isTrue();
        assertThat(runs.steps(94001, 94002, run).get(0).status()).isEqualTo("FAILED");
        assertThat(runs.active(94001, 94002, 1)).isNull();
    }

    @Test
    void canceledRunCollectsSubmittedResultWithoutChangingSelection() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001L, 94002L, 1, 99L, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94101L, null, null, true, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=94101 where run_id=?", run);
        runs.cancel(94001, 94002, run, now);
        assertThat(runs.active(94001, 94002, 1)).isEqualTo(run);
        assertThat(runs.reconcile(94001, 94002, run, 94101, 94101, now)).isTrue();
        assertThat(runs.active(94001, 94002, 1)).isNull();
        assertThat(runs.steps(94001, 94002, run).get(0).resultId()).isEqualTo(94101L);
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=94101", Long.class)).isNull();
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, run)).isEqualTo("CANCELED");
    }

    @Test
    void reconcilesOnlyLinkedSuccessfulResultAndPausesOnManualSelectionConflict() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001L, 94002L, 1, 99L, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94101L, null, null, true, false, null, "{}", null),
            new VideoContinuationRunRepository.Shot(94102L, 94101L, null, false, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=storyboard_id where run_id=?", run);
        assertThat(runs.reconcile(94999L, 94002L, run, 94101L, 94101L, now)).isFalse();
        assertThat(runs.reconcile(94001L, 94002L, run, 94101L, 94102L, now)).isFalse();
        assertThat(runs.reconcile(94001L, 94002L, run, 94101L, 94101L, now)).isTrue();
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=94101", Long.class)).isEqualTo(94101L);
        assertThat(runs.steps(94001L, 94002L, run).get(0).status()).isEqualTo("SUCCEEDED");
        assertThat(runs.reconcile(94001L, 94002L, run, 94102L, 94102L, now)).isFalse();
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, run)).isEqualTo("PAUSED");
        assertThat(runs.steps(94001L, 94002L, run).get(1).status()).isEqualTo("RESULT_CONFLICT");
        assertThat(jdbc.queryForObject("select current_video_result_id from storyboard where id=94102", Long.class)).isEqualTo(94102L);
        assertThat(runs.active(94001, 94002, 1)).isEqualTo(run);
        assertThat(runs.resume(94001, 94002, run, now)).isFalse();
    }

    @Test
    void lastSuccessfulResultReleasesEpisodeSlotAndCannotBeAppliedTwice() {
        var now = java.time.LocalDateTime.now();
        long run = runs.create(94001L, 94002L, 1, 99L, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94101L, null, null, true, false, null, "{}", null)), now);
        jdbc.update("update video_continuation_step set status='SUBMITTED',task_id=94101 where run_id=?", run);
        assertThat(runs.reconcile(94001, 94002, run, 94101, 94101, now)).isTrue();
        assertThat(runs.active(94001, 94002, 1)).isNull();
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, run))
            .isEqualTo("SUCCEEDED");
        assertThat(runs.reconcile(94001, 94002, run, 94101, 94101, now)).isFalse();
    }

    @Test
    void runDependencyBindsItsFrozenPredecessorOnceAndHonorsPause() {
        var now = java.time.LocalDateTime.of(2026, 11, 29, 20, 0);
        long run = runs.create(94001L, 94002L, 1, 99L, java.math.BigDecimal.TEN, java.util.List.of(
            new VideoContinuationRunRepository.Shot(94102L, 94101L, 94102L, false, false, 94102L, "{}", null),
            new VideoContinuationRunRepository.Shot(94103L, 94102L, null, false, false, null, "{}", null)), now);
        assertThat(runs.bindPredecessor(94999L, 94002L, run, 94103L)).isFalse();
        runs.pause(94001L, 94002L, run, now);
        assertThat(runs.bindPredecessor(94001L, 94002L, run, 94103L)).isFalse();
        runs.resume(94001L, 94002L, run, now);
        jdbc.update("update storyboard set current_video_result_id=null where id=94102");
        assertThat(runs.bindPredecessor(94001L, 94002L, run, 94103L)).isTrue();
        assertThat(runs.steps(94001L, 94002L, run).get(1).sourceResultId()).isEqualTo(94102L);
        assertThat(runs.bindPredecessor(94001L, 94002L, run, 94103L)).isFalse();
    }

    @Test
    void sequenceUsesEpisodeOrderAndRequiresExplicitSourceAcrossSelectionGaps() {
        var permissions = org.mockito.Mockito.mock(com.antshorttv.rbac.ProjectPermissionGuard.class);
        var planner = new VideoContinuationSequenceService(jdbc, service, permissions);
        var choices = java.util.List.of(
            new VideoContinuationSequenceService.Choice(94103L, false, false, false, null),
            new VideoContinuationSequenceService.Choice(94102L, false, false, false, null));
        var sequence = planner.plan(94001L, 94002L, 1, choices);
        assertThat(sequence).extracting(VideoContinuationSequenceService.Item::storyboardId).containsExactly(94102L, 94103L);
        assertThat(sequence.get(0).reusedResultId()).isEqualTo(94102L);
        assertThat(sequence.get(1).predecessorStoryboardId()).isEqualTo(94102L);
        assertThat(sequence.get(1).sourceResultId()).isEqualTo(94102L);
        assertThatThrownBy(() -> planner.plan(94001L, 94002L, 1, java.util.List.of(choices.get(0))))
            .isInstanceOf(BusinessException.class);
        var explicit = new VideoContinuationSequenceService.Choice(94103L, false, false, true, 94102L);
        assertThat(planner.plan(94001L, 94002L, 1, java.util.List.of(explicit)).get(0).sourceResultId()).isEqualTo(94102L);
        assertThatThrownBy(() -> planner.plan(94001L, 94002L, 1,
            java.util.List.of(new VideoContinuationSequenceService.Choice(94104L, false, true, false, null))))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void explicitRegenerationCreatesDependencyOnNewResultInsteadOfOldSelection() {
        var planner = new VideoContinuationSequenceService(jdbc, service,
            org.mockito.Mockito.mock(com.antshorttv.rbac.ProjectPermissionGuard.class));
        var sequence = planner.plan(94001L, 94002L, 1, java.util.List.of(
            new VideoContinuationSequenceService.Choice(94102L, true, true, false, null),
            new VideoContinuationSequenceService.Choice(94103L, false, false, false, null)));
        assertThat(sequence.get(0).reusedResultId()).isNull();
        assertThat(sequence.get(0).expectedSelectedResultId()).isEqualTo(94102L);
        assertThat(sequence.get(1).sourceResultId()).isNull();
        assertThat(sequence.get(1).predecessorStoryboardId()).isEqualTo(94102L);
    }

    @Test
    void persistsFrozenChoiceAndClearsItWhenDisabled() {
        var permissions = org.mockito.Mockito.mock(com.antshorttv.rbac.ProjectPermissionGuard.class);
        var settings = new VideoContinuationSettingsService(jdbc, service, permissions, true);
        var enabled = new VideoContinuationSettingsService.Settings(true, 94102L, true);
        assertThat(settings.save(94001L, 94002L, 94103L, enabled)).isEqualTo(enabled);
        jdbc.update("update storyboard set current_video_result_id=null where id=94102");
        assertThat(settings.get(94001L, 94002L, 94103L)).isEqualTo(enabled);
        assertThat(settings.save(94001L, 94002L, 94103L,
            new VideoContinuationSettingsService.Settings(false, 94102L, true)))
            .isEqualTo(new VideoContinuationSettingsService.Settings(false, null, false));
        assertThat(settings.get(94001L, 94002L, 94103L).sourceResultId()).isNull();
        org.mockito.Mockito.verify(permissions, org.mockito.Mockito.atLeastOnce())
            .require(94001L, 94002L, "STORYBOARD:EDIT");
    }

    @Test
    void invalidChoiceCannotReplaceSavedConfiguration() {
        var permissions = org.mockito.Mockito.mock(com.antshorttv.rbac.ProjectPermissionGuard.class);
        var settings = new VideoContinuationSettingsService(jdbc, service, permissions, true);
        var enabled = new VideoContinuationSettingsService.Settings(true, 94102L, false);
        settings.save(94001L, 94002L, 94103L, enabled);
        assertThatThrownBy(() -> settings.save(94001L, 94002L, 94103L,
            new VideoContinuationSettingsService.Settings(true, 94104L, false)))
            .isInstanceOf(BusinessException.class);
        assertThat(settings.get(94001L, 94002L, 94103L)).isEqualTo(enabled);
        assertThatThrownBy(() -> settings.save(94001L, 94002L, 94103L,
            new VideoContinuationSettingsService.Settings(true, null, false)))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> settings.get(94999L, 94002L, 94103L))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void disabledFeatureRejectsEnablingButAllowsClearingExistingSettings() {
        var permissions = org.mockito.Mockito.mock(com.antshorttv.rbac.ProjectPermissionGuard.class);
        var active = new VideoContinuationSettingsService(jdbc, service, permissions, true);
        var original = new VideoContinuationSettingsService.Settings(true, 94102L, true);
        active.save(94001L, 94002L, 94103L, original);
        var disabled = new VideoContinuationSettingsService(jdbc, service, permissions, false);
        assertThatThrownBy(() -> disabled.save(94001L, 94002L, 94103L,
            new VideoContinuationSettingsService.Settings(true, 94102L, false)))
            .isInstanceOf(BusinessException.class);
        assertThat(disabled.get(94001L, 94002L, 94103L)).isEqualTo(original);
        disabled.save(94001L, 94002L, 94103L, new VideoContinuationSettingsService.Settings(false, null, false));
        assertThat(disabled.get(94001L, 94002L, 94103L).enabled()).isFalse();
    }

    @Test
    void reusedResultMustBelongToTheExactShotAndRemainAvailable() {
        assertThat(service.requireResult(94001L, 94002L, 94102L, 94102L).selected()).isTrue();
        assertThatThrownBy(() -> service.requireResult(94001L, 94002L, 94103L, 94102L))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.requireResult(94999L, 94002L, 94102L, 94102L))
            .isInstanceOf(BusinessException.class);
        jdbc.update("update ai_video_task set status='FAILED' where id=94102");
        assertThatThrownBy(() -> service.requireResult(94001L, 94002L, 94102L, 94102L))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void usesImmediateEpisodePredecessorDespiteNumberGaps() {
        var sources = service.options(94001L, 94002L, 94103L);
        assertThat(sources).hasSize(1);
        assertThat(sources.get(0).resultId()).isEqualTo(94102L);
        assertThat(sources.get(0).storyboardId()).isEqualTo(94102L);
        assertThat(sources.get(0).selected()).isTrue();
        assertThat(service.require(94001L, 94002L, 94103L, 94102L).storageKey())
            .isEqualTo("materials/94001/94002/videos/94102.mp4");
        assertThat(service.options(94001L, 94002L, 94101L)).isEmpty();
    }

    @Test
    void rejectsOtherEpisodesNonAdjacentSourcesAndForeignScope() {
        for (long id : new long[]{94101, 94103, 94104}) {
            assertThatThrownBy(() -> service.require(94001L, 94002L, 94103L, id))
                .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> service.options(94099L, 94002L, 94103L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.options(94001L, 94099L, 94103L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void neverFallsBackToOlderShotWhenPreviousVideoIsUnavailable() {
        jdbc.update("update ai_video_task set status='FAILED' where id=94102");
        assertThat(service.options(94001L, 94002L, 94103L)).isEmpty();
        jdbc.update("update ai_video_task set status='SUCCEEDED' where id=94102");
        jdbc.update("update ai_video_result set storage_path='materials/94001/99999/foreign.mp4' where id=94102");
        assertThat(service.options(94001L, 94002L, 94103L)).isEmpty();
        jdbc.update("update ai_video_result set storage_path='materials/94001/94002/video.mp4',status='DELETED' where id=94102");
        assertThat(service.options(94001L, 94002L, 94103L)).isEmpty();
    }
}

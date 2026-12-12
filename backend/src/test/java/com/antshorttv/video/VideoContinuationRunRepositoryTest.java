package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class VideoContinuationRunRepositoryTest {
    @Autowired VideoContinuationRunRepository runs;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired VideoContinuationSourceService sources;

    @Test
    void preservesLedgerPrecisionForBudgetAndAccumulatedReservations() {
        long id = runs.create(1, 2, 1, 9, new BigDecimal("0.00000003"), List.of(
            new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null),
            new VideoContinuationRunRepository.Shot(4, null, null, true, false, null, "{}", null)), LocalDateTime.now());
        jdbc.update("update video_continuation_step set reserved_points=? where run_id=?",
            new BigDecimal("0.00000001"), id);
        assertThat(jdbc.queryForObject("select budget_limit from video_continuation_run where id=?", BigDecimal.class, id))
            .isEqualByComparingTo("0.00000003");
        assertThat(jdbc.queryForObject("select sum(reserved_points) from video_continuation_step where run_id=?", BigDecimal.class, id))
            .isEqualByComparingTo("0.00000002");
    }

    @Test
    void allReusedShotsFinishWithoutClaimingEpisodeSlot() {
        var now = LocalDateTime.now();
        var shots = List.of(new VideoContinuationRunRepository.Shot(3, null, 31L, false, false, 31L, "{}", null));
        long id = runs.create(1, 2, 1, 9, BigDecimal.ZERO, shots, now);
        assertThat(runs.active(1, 2, 1)).isNull();
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, id))
            .isEqualTo("SUCCEEDED");
        assertThat(runs.claim(1, 2, id, "worker", now)).isNull();
        assertThat(runs.steps(1, 2, id).get(0).resultId()).isEqualTo(31L);
        assertThat(runs.create(1, 2, 1, 9, BigDecimal.ZERO, shots, now)).isNotEqualTo(id);
    }

    @Test
    void cancelRevokesPreparationWithoutWaitingForItsLease() {
        var now = LocalDateTime.now();
        long id = runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(
            new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null)), now);
        runs.claim(1, 2, id, "owner", now);
        assertThat(runs.cancel(1, 2, id, now)).isTrue();
        assertThat(runs.active(1, 2, 1)).isNull();
        assertThat(runs.owns(1, 2, id, 3, "owner", now)).isFalse();
        assertThat(runs.steps(1, 2, id).get(0).status()).isEqualTo("CANCELED");
    }

    @Test
    void resumeNeverRestoresThePausedWorkersClaim() {
        var now = LocalDateTime.of(2026, 11, 29, 20, 0);
        long id = runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(
            new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null)), now);
        runs.claim(1, 2, id, "old", now);
        runs.pause(1, 2, id, now.plusSeconds(1));
        runs.resume(1, 2, id, now.plusSeconds(2));
        assertThat(runs.owns(1, 2, id, 3, "old", now.plusSeconds(2))).isFalse();
        assertThat(runs.claim(1, 2, id, "new", now.plusSeconds(2))).isNotNull();
        assertThat(runs.owns(1, 2, id, 3, "new", now.plusSeconds(2))).isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"FAILED", "CANCELED"})
    void ordinaryResumeCannotReactivateTerminalFailure(String status) {
        var now = LocalDateTime.now();
        long id = runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(
            new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null)), now);
        runs.pause(1, 2, id, now);
        jdbc.update("update video_continuation_step set status=?,task_id=71,reserved_points=3 where run_id=?", status, id);

        assertThat(runs.resume(1, 2, id, now)).isFalse();
        assertThat(jdbc.queryForObject("select status from video_continuation_run where id=?", String.class, id))
            .isEqualTo("PAUSED");
        assertThat(runs.steps(1, 2, id).get(0).status()).isEqualTo(status);
        assertThat(jdbc.queryForObject("select task_id from video_continuation_step where run_id=?", Long.class, id))
            .isEqualTo(71L);
        assertThat(jdbc.queryForObject("select reserved_points from video_continuation_step where run_id=?", BigDecimal.class, id))
            .isEqualByComparingTo("3");
    }

    @Test
    void claimsOnlyFirstUnfinishedStepAndFencesExpiredPreparation() {
        var now = LocalDateTime.of(2026, 11, 29, 20, 0);
        long id = runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(
            new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null),
            new VideoContinuationRunRepository.Shot(4, 3L, null, false, false, null, "{}", null)), now);
        assertThat(runs.claim(99, 2, id, "a", now)).isNull();
        var first = runs.claim(1, 2, id, "a", now);
        assertThat(first.storyboardId()).isEqualTo(3L);
        assertThat(runs.claim(1, 2, id, "b", now)).isNull();
        assertThat(runs.owns(1, 2, id, 3, "a", now)).isTrue();
        var recovered = new VideoContinuationRunRepository(jdbc, sources);
        assertThat(recovered.claim(1, 2, id, "b", now.plusMinutes(11)).storyboardId()).isEqualTo(3L);
        assertThat(recovered.steps(1, 2, id).get(0).snapshotJson()).isEqualTo("{}");
        assertThat(recovered.owns(1, 2, id, 3, "b", now.plusMinutes(11))).isTrue();
        assertThat(runs.owns(1, 2, id, 3, "a", now.plusMinutes(11))).isFalse();
        runs.pause(1, 2, id, now.plusMinutes(11));
        assertThat(runs.owns(1, 2, id, 3, "b", now.plusMinutes(11))).isFalse();
        assertThat(runs.claim(1, 2, id, "c", now.plusMinutes(22))).isNull();
        runs.resume(1, 2, id, now.plusMinutes(22));
        jdbc.update("update video_continuation_step set status='SUBMIT_UNKNOWN' where run_id=? and position_no=0", id);
        assertThat(recovered.claim(1, 2, id, "c", now.plusMinutes(22))).isNull();
        jdbc.update("update video_continuation_step set status='SUCCEEDED',result_id=31 where run_id=? and position_no=0", id);
        assertThat(runs.claim(1, 2, id, "c", now.plusMinutes(22))).isNull();
        jdbc.update("update video_continuation_step set source_result_id=31 where run_id=? and position_no=1", id);
        assertThat(runs.claim(1, 2, id, "c", now.plusMinutes(22)).storyboardId()).isEqualTo(4L);
    }

    @Test
    void pauseRetainsEpisodeSlotAndCancelPreservesSubmittedWork() {
        var now = LocalDateTime.of(2026, 11, 29, 20, 0);
        var shots = List.of(
            new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null),
            new VideoContinuationRunRepository.Shot(4, 3L, null, false, false, null, "{}", null));
        long id = runs.create(1, 2, 1, 9, BigDecimal.TEN, shots, now);
        assertThat(runs.pause(1, 99, id, now)).isFalse();
        assertThat(runs.pause(1, 2, id, now)).isTrue();
        assertThat(runs.active(1, 2, 1)).isEqualTo(id);
        assertThat(runs.resume(1, 2, id, now)).isTrue();
        jdbc.update("update video_continuation_step set status='SUBMITTED' where run_id=? and position_no=0", id);
        assertThat(runs.cancel(1, 2, id, now)).isTrue();
        assertThat(runs.steps(1, 2, id)).extracting(VideoContinuationRunRepository.Step::status)
            .containsExactly("SUBMITTED", "CANCELED");
        assertThat(runs.active(1, 2, 1)).isEqualTo(id);
        assertThat(runs.resume(1, 2, id, now)).isFalse();
        jdbc.update("update video_continuation_step set status='SUCCEEDED' where run_id=? and position_no=0", id);
        runs.cancel(1, 2, id, now);
        assertThat(runs.active(1, 2, 1)).isNull();
        assertThat(runs.create(1, 2, 1, 9, BigDecimal.TEN, shots, now)).isNotEqualTo(id);
    }

    @Test
    void freezesSequenceAndPreventsTwoActiveRunsForTheSameEpisode() {
        var now = LocalDateTime.of(2026, 11, 29, 20, 0);
        var shots = List.of(
            new VideoContinuationRunRepository.Shot(3, null, 31L, false, false, 31L, "{\"prompt\":\"first\"}", null),
            new VideoContinuationRunRepository.Shot(4, 3L, null, false, true, 41L, "{\"prompt\":\"next\"}", null));
        long id = runs.create(1, 2, 1, 9, new BigDecimal("100.00"), shots, now);
        assertThat(runs.active(1, 2, 1)).isEqualTo(id);
        assertThat(runs.steps(1, 2, id)).hasSize(2);
        assertThat(runs.steps(1, 2, id).get(0).status()).isEqualTo("REUSED");
        var next = runs.steps(1, 2, id).get(1);
        assertThat(next.predecessorStoryboardId()).isEqualTo(3L);
        assertThat(next.expectedSelectedResultId()).isEqualTo(41L);
        assertThat(next.snapshotJson()).isEqualTo("{\"prompt\":\"next\"}");
        assertThatThrownBy(() -> runs.create(1, 2, 1, 9, BigDecimal.TEN, shots, now))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        assertThat(runs.steps(99, 2, id)).isEmpty();
        assertThat(runs.steps(1, 99, id)).isEmpty();
        assertThat(runs.active(99, 2, 1)).isNull();
        assertThat(runs.create(1, 2, 2, 9, BigDecimal.TEN, shots, now)).isNotEqualTo(id);
    }

    @Test
    void rejectsDuplicateShotsAndMissingExternalPredecessorBeforeCreatingRun() {
        var now = LocalDateTime.of(2026, 11, 29, 20, 0);
        var shot = new VideoContinuationRunRepository.Shot(3, 2L, null, false, false, null, "{}", null);
        assertThatThrownBy(() -> runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(shot), now))
            .isInstanceOf(IllegalArgumentException.class);
        var independent = new VideoContinuationRunRepository.Shot(3, null, null, true, false, null, "{}", null);
        assertThatThrownBy(() -> runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(independent, independent), now))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(runs.active(1, 2, 1)).isNull();
    }

    @Test
    void freezesExternalPredecessorResultWithoutReusingItAsCurrentShotResult() {
        var now = LocalDateTime.of(2026, 11, 29, 20, 0);
        var shot = new VideoContinuationRunRepository.Shot(3, 2L, null, false, true, 31L, "{}", 21L);
        long id = runs.create(1, 2, 1, 9, BigDecimal.TEN, List.of(shot), now);
        var step = runs.steps(1, 2, id).get(0);
        assertThat(step.sourceResultId()).isEqualTo(21L);
        assertThat(step.resultId()).isNull();
        assertThat(step.status()).isEqualTo("WAITING");
        var invalid = new VideoContinuationRunRepository.Shot(4, null, null, true, false, null, "{}", 21L);
        assertThatThrownBy(() -> runs.create(1, 2, 2, 9, BigDecimal.TEN, List.of(invalid), now))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

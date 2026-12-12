package com.antshorttv.video;

import static org.mockito.Mockito.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class VideoContinuationRunSchedulerTest {
    @Test
    void continuesAfterOneRunFailsAndDoesNothingWhenDisabled() {
        var jdbc = mock(JdbcTemplate.class);
        var worker = mock(VideoContinuationRunWorker.class);
        when(jdbc.queryForList(anyString(), eq(Long.class))).thenReturn(List.of(1L, 2L));
        doThrow(new IllegalStateException("database unavailable")).when(worker).process(1L);
        new VideoContinuationRunScheduler(jdbc, worker, false).tick();
        verifyNoInteractions(worker, jdbc);
        new VideoContinuationRunScheduler(jdbc, worker, true).tick();
        verify(worker).process(1L);
        verify(worker).process(2L);
    }
}

package com.antshorttv.video;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class VideoTailClipSchedulerTest {
    @Test
    void failedClipDoesNotPreventProcessingNextCandidate() throws Exception {
        var repository = mock(VideoTailClipRepository.class);
        var worker = mock(VideoTailClipWorker.class);
        when(repository.available(any(), eq(4))).thenReturn(List.of(1L, 2L));
        when(worker.process(1L)).thenThrow(new java.io.IOException("failure"));
        var preparations = mock(VideoTailPreparationRepository.class);
        var probe = mock(VideoTailPreparationWorker.class);
        when(preparations.available(any())).thenReturn(List.of(3L));
        new VideoTailClipScheduler(repository, worker, preparations, probe, Clock.systemUTC()).tick();
        var order = inOrder(probe, worker);
        order.verify(probe).process(3L);
        order.verify(worker).process(1L);
        verify(worker).process(1L);
        verify(worker).process(2L);
    }
}

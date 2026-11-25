package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class AsyncImageTaskStoreTest {
    @Test void restartKeepsAcceptedTaskAndCannotAcquireAnotherSubmission() {
        var jdbc = database();
        var store = new AsyncImageTaskStore(jdbc);
        var snapshot = new AsyncImageTaskStore.Snapshot("http://gateway", "encrypted-key", 2L,
            3L, "OpenAI", "gpt-image-2", "source-123", "ap-guangzhou", "images/");
        assertThat(store.begin(10L, 20L, snapshot)).isTrue();
        assertThat(store.begin(10L, 21L, snapshot)).isFalse();
        store.accept(10L, "imgtask_0123456789abcdef0123456789abcdef", Instant.now().plusSeconds(600), Instant.now());
        var recovered = new AsyncImageTaskStore(jdbc);
        assertThat(recovered.begin(10L, 22L, snapshot)).isFalse();
        var state = recovered.find(10L);
        assertThat(state.taskId()).isEqualTo("imgtask_0123456789abcdef0123456789abcdef");
        assertThat(state.attemptId()).isEqualTo(20L);
        assertThat(state.snapshot().keyCipher()).isEqualTo("encrypted-key");
        assertThat(state.snapshot().origin()).isEqualTo("http://gateway");
    }

    @Test void unknownSubmissionRemainsGuardedAndCompletedResultsSurviveRestart() {
        var jdbc = database();
        var store = new AsyncImageTaskStore(jdbc);
        var snapshot = new AsyncImageTaskStore.Snapshot("http://gateway", "cipher", 2L,
            3L, "OpenAI", "gpt-image-2", "source-123", "ap-guangzhou", "images/");
        store.begin(11L, 23L, snapshot);
        assertThat(new AsyncImageTaskStore(jdbc).find(11L).status()).isEqualTo("SUBMITTING");
        assertThat(new AsyncImageTaskStore(jdbc).begin(11L, 24L, snapshot)).isFalse();
        store.accept(11L, "imgtask_0123456789abcdef0123456789abcdef", Instant.now().plusSeconds(600), Instant.now());
        store.complete(11L, "[\"https://source/image.png\"]");
        store.complete(11L, "[\"https://different/image.png\"]");
        assertThat(new AsyncImageTaskStore(jdbc).find(11L).resultJson()).isEqualTo("[\"https://source/image.png\"]");
    }

    private JdbcTemplate database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V179__async_image_task.sql")).execute(source);
        return new JdbcTemplate(source);
    }
}

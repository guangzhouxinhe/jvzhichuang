package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgCloudAsyncImageProtocolTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AgCloudAsyncImageProtocol protocol = new AgCloudAsyncImageProtocol(json);

    @Test void usesSpGenerationRequestAndAcceptsGenerationId() throws Exception {
        var body = protocol.body("sp-gpt-image-2", new AiImageRequest("fox", null, null, "1:1", 1, List.of()));
        assertThat(body).containsEntry("model", "sp-gpt-image-2").containsEntry("prompt", "fox");
        var accepted = protocol.accepted(json.readTree("{\"id\":\"gen_abc\",\"status\":\"queued\"}"), Instant.EPOCH, 1800);
        assertThat(accepted.expiresAt()).isEqualTo(1800);
        assertThat(new AiImageRequest("test",null,null,null,1,List.of()).timeoutSeconds()).isEqualTo(180);
        assertThat(accepted.taskId())
            .isEqualTo("gen_abc");
    }

    @Test void parsesSucceededUrlAndBase64Results() throws Exception {
        var result = protocol.result("gen_abc", json.readTree("{\"id\":\"gen_abc\",\"status\":\"succeeded\",\"data\":[{\"url\":\"https://cdn.example/image.png\"},{\"b64_json\":\"aGVsbG8=\",\"mime_type\":\"image/png\"}]}"));
        assertThat(result.urls()).containsExactly("https://cdn.example/image.png", "data:application/octet-stream;base64,aGVsbG8=");
    }
}

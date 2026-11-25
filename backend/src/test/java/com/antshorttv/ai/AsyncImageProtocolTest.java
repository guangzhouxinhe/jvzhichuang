package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AsyncImageProtocolTest {
    final ObjectMapper json = new ObjectMapper();
    final AsyncImageProtocol protocol = new AsyncImageProtocol(json);
    final String id = "imgtask_0123456789abcdef0123456789abcdef";

    @Test void usesImageModelAndOmitsStandardQuality() {
        var body = protocol.body("gpt-image-2", new AiImageRequest("角色", "文字", null, "16:9", 2, List.of(), "STANDARD", "png"));
        assertThat(body.get("model")).isEqualTo("gpt-image-2");
        assertThat(body.get("n")).isEqualTo(2);
        assertThat(body.get("prompt").toString()).contains("角色", "文字");
        assertThat(body).doesNotContainKeys("quality", "tools", "stream");
    }

    @Test void acceptsTaskAndRejectsForeignPollingUrl() throws Exception {
        var body = json.readTree("{\"task_id\":\""+id+"\",\"status\":\"processing\",\"expires_at\":2000000000,\"poll_url\":\"/v1/images/tasks/"+id+"\"}");
        assertThat(protocol.accepted(body, Instant.ofEpochSecond(1900000000)).taskId()).isEqualTo(id);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body).put("poll_url", "https://evil.example/token");
        assertThatThrownBy(() -> protocol.accepted(body, Instant.ofEpochSecond(1900000000))).isInstanceOf(AiGatewayException.class);
    }

    @Test void failedHttp200IsNotACompletedImage() throws Exception {
        assertThat(protocol.result(id, json.readTree("{\"task_id\":\""+id+"\",\"status\":\"failed\",\"error\":{\"message\":\"offload failed\"}}" )).status()).isEqualTo("failed");
        assertThatThrownBy(() -> protocol.result(id, json.readTree("{\"task_id\":\""+id+"\",\"status\":\"completed\",\"result\":{\"data\":[]}}"))).isInstanceOf(AiGatewayException.class);
    }
}

package com.antshorttv.aiimage;

import com.antshorttv.ai.AiImageRequest;
import com.antshorttv.ai.AsyncImageProtocol;
import com.antshorttv.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GptImageOptionsTest {
    @Test void onlyXinjiGptUsesOptions() {
        var options = GptImageOptions.fromBatch(Map.of("gpt_resolution","4K","gpt_quality","high"));
        for (String code : List.of("gpt-image-2", "gpt-image-2.5-flare", "gpt-image-2.5-sunburst")) {
            assertEquals(options, GptImageOptions.forModel("OpenAI", code, options));
            assertNull(GptImageOptions.forModel("AGCloud", code, options));
        }
        assertNull(GptImageOptions.forModel("OpenAI", "gemini-image", options));
        assertThrows(BusinessException.class, () -> GptImageOptions.forModel("OpenAI","gpt-image-2",
            new GptImageOptions("8K","high")));
        assertNull(GptImageOptions.fromBatch(Map.of()));
    }

    @Test void sendsPixelDimensionsAndQualityWithReferences() {
        var protocol = new AsyncImageProtocol(new ObjectMapper());
        var body = protocol.body("gpt-image-2", new AiImageRequest("test", null,
            GptImageOptions.size("4K","9:16"), "9:16", 1, List.of("https://example.org/ref"), "high", null));
        assertEquals("2160x3840", body.get("size"));
        assertEquals("high", body.get("quality"));
        assertTrue(body.containsKey("images"));
        assertEquals("3840x2160", GptImageOptions.size("4K","16:9"));
        assertNull(GptImageOptions.size("STANDARD","16:9"));
        for (String tier : List.of("2K","4K")) {
            for (String ratio : List.of("16:9","9:16","1:1","4:3","3:4")) {
                var wh = GptImageOptions.size(tier,ratio).split("x");
                int w = Integer.parseInt(wh[0]), h = Integer.parseInt(wh[1]);
                assertTrue(w % 16 == 0 && h % 16 == 0 && w * h <= 8294400);
                assertEquals(w * Integer.parseInt(ratio.split(":")[1]), h * Integer.parseInt(ratio.split(":")[0]));
            }
        }
    }
}

package com.antshorttv.video;

import com.antshorttv.ai.AiSecretCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class SandAiVideoProviderAdapter extends SeedanceArkVideoProviderAdapter {
    public static final String CODE = "SAND_AI";

    public SandAiVideoProviderAdapter(AiSecretCodec secretCodec, ObjectMapper objectMapper) {
        super(secretCodec, objectMapper);
    }

    @Override
    public String providerCode() {
        return CODE;
    }
}

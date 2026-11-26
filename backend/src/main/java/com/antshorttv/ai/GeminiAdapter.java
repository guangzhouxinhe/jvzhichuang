package com.antshorttv.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class GeminiAdapter extends AbstractCompatibleProviderAdapter {
    private final GeminiNativeImageClient images;
    @org.springframework.beans.factory.annotation.Value("${ai.gemini.image-timeout-seconds:180}")
    private int imageTimeoutSeconds = 180;

    public GeminiAdapter(AiSecretCodec aiSecretCodec, ObjectMapper objectMapper) {
        super(aiSecretCodec, objectMapper);
        images = new GeminiNativeImageClient(aiSecretCodec, objectMapper);
    }

    // Gemini 图片使用原生协议；文本仍保留既有兼容协议。
    @Override
    public AiImageResponse image(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiImageRequest request) {
        return image(provider, config, model, request, java.util.UUID.randomUUID().toString());
    }

    @Override
    public AiImageResponse image(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiImageRequest request, String idempotencyKey) {
        if (shouldUseLocalMock(config)) return super.image(provider, config, model, request, idempotencyKey);
        return images.generate(config, model, request, idempotencyKey, imageTimeoutSeconds);
    }

    @Override
    public String providerCode() {
        return "Gemini";
    }
}

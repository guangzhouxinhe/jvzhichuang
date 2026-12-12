package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.antshorttv.storage.ObjectStorageProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.List;
import org.springframework.stereotype.Component;

/** AGCloud's Gemini-compatible image endpoint uses Bearer auth and an OpenAI-style model catalog. */
@Component
public class AgCloudImageAdapter extends AiProviderAdapter {
    public static final String CODE = "AGCloud";
    private final GeminiNativeImageClient images;
    private final ObjectStorageProperties storage;

    public AgCloudImageAdapter(AiSecretCodec secrets, ObjectMapper json, ObjectStorageProperties storage) {
        images = new GeminiNativeImageClient(secrets, json, CODE);
        this.storage = storage;
    }

    @Override
    public String providerCode() {
        return CODE;
    }

    @Override
    public AiTextResponse text(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiTextRequest request) {
        throw new AiGatewayException(ErrorCode.AI_PROVIDER_NOT_SUPPORTED, "AGCloud 当前仅接入生图模型。");
    }

    @Override
    public AiImageResponse image(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiImageRequest request) {
        return image(provider, config, model, request, java.util.UUID.randomUUID().toString());
    }

    @Override
    public AiImageResponse image(AiProviderEntity provider, AiProviderConfigEntity config, AiModelEntity model, AiImageRequest request, String idempotencyKey) {
        for (String reference : request.referenceImages() == null ? List.<String>of() : request.referenceImages()) {
            if (reference == null || (!reference.startsWith("data:") && !isObjectStorageUrl(reference))) {
                throw new AiGatewayException(ErrorCode.VALIDATION_ERROR, "AGCloud 参考图必须来自项目对象存储或为内嵌图片。");
            }
        }
        return images.generate(config, model, request, idempotencyKey, ImageGenerationTimeout.SECONDS);
    }

    private boolean isObjectStorageUrl(String reference) {
        try {
            URI url = URI.create(reference);
            if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getPort() != -1 || url.getUserInfo() != null) return false;
            String cosHost = "%s.cos.%s.myqcloud.com".formatted(storage.getBucket(), storage.getRegion());
            String cdnHost = storage.getCdnDomain() == null ? null : URI.create(storage.getCdnDomain()).getHost();
            return url.getHost().equalsIgnoreCase(cosHost) || url.getHost().equalsIgnoreCase(cdnHost);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}

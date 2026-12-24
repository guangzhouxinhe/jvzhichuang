package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.antshorttv.video.GptProtoVideoProviderAdapter;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class AiModelRouter {
    private final AiModelMapper aiModelMapper;
    private final AiProviderMapper aiProviderMapper;
    private final AiProviderConfigMapper aiProviderConfigMapper;
    private final AiModelCapabilityMapper aiModelCapabilityMapper;
    private final Map<String, AiProviderAdapter> adapters;

    public AiModelRouter(
        AiModelMapper aiModelMapper,
        AiProviderMapper aiProviderMapper,
        AiProviderConfigMapper aiProviderConfigMapper,
        AiModelCapabilityMapper aiModelCapabilityMapper,
        List<AiProviderAdapter> adapters
    ) {
        this.aiModelMapper = aiModelMapper;
        this.aiProviderMapper = aiProviderMapper;
        this.aiProviderConfigMapper = aiProviderConfigMapper;
        this.aiModelCapabilityMapper = aiModelCapabilityMapper;
        this.adapters = adapters.stream().collect(Collectors.toMap(adapter -> adapter.providerCode().toUpperCase(Locale.ROOT), Function.identity()));
    }

    public AiModelRoute route(Long modelId, String serviceType) {
        return route(modelId, capabilityForServiceType(serviceType));
    }

    public AiModelRoute route(Long modelId, AiCapability capability) {
        String serviceType = capability.modelServiceType();
        AiModelEntity model = modelId == null ? defaultModel(capability) : aiModelMapper.selectById(modelId);
        if (model == null) {
            throw new AiGatewayException(ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型不存在。");
        }
        if (!serviceType.equals(model.getServiceType())) {
            throw new AiGatewayException(ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型类型不匹配。");
        }
        if (!"ENABLED".equals(model.getStatus())) {
            throw new AiGatewayException(ErrorCode.AI_MODEL_DISABLED, "AI 模型已停用。");
        }
        if (!hasEnabledCapability(model.getId(), capability)) {
            throw new AiGatewayException(ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型未启用所需能力。");
        }
        AiProviderEntity provider = aiProviderMapper.selectById(model.getProviderId());
        if (provider == null) {
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_NOT_FOUND, "AI 服务商不存在。");
        }
        if (!"ENABLED".equals(provider.getStatus())) {
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_DISABLED, "AI 服务商已停用。");
        }
        AiProviderConfigEntity config = aiProviderConfigMapper.selectOne(new LambdaQueryWrapper<AiProviderConfigEntity>()
            .eq(AiProviderConfigEntity::getProviderId, provider.getId())
            .last("limit 1"));
        String adapterCode = ANTV_4K.equals(provider.getCode()) && capability == AiCapability.IMAGE
            ? "OpenAI" : VolcengineProviderCodes.adapterCode(provider.getCode());
        AiProviderAdapter adapter = adapters.get(adapterCode.toUpperCase(Locale.ROOT));
        if (config == null || !"ENABLED".equals(config.getStatus())
            || (adapter instanceof GptProtoVideoProviderAdapter gptProto ? !gptProto.configured()
                : config.getApiKeyCipher() == null || config.getApiKeyCipher().isBlank())) {
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_DISABLED, "AI 服务商配置不可用。");
        }
        if (adapter == null) {
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_NOT_SUPPORTED, "AI 服务商暂未接入 Gateway。");
        }
        return new AiModelRoute(model, provider, config, adapter);
    }

    public static final String ANTV_4K = "ANTV_IMAGE_4K";

    // Keep the selected model and its pricing; only the async upstream account changes.
    AiModelRoute antv4k(AiModelRoute original) {
        if (ANTV_4K.equals(original.provider().getCode())) return original;
        if (!"OpenAI".equals(original.provider().getCode()) || !"IMAGE".equals(original.model().getServiceType()))
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_NOT_SUPPORTED, "仅支持 ANTV 生图模型。");
        var provider = aiProviderMapper.selectOne(new LambdaQueryWrapper<AiProviderEntity>()
            .eq(AiProviderEntity::getCode, ANTV_4K).eq(AiProviderEntity::getStatus, "ENABLED"));
        var config = provider == null ? null : aiProviderConfigMapper.selectOne(new LambdaQueryWrapper<AiProviderConfigEntity>()
            .eq(AiProviderConfigEntity::getProviderId, provider.getId()).eq(AiProviderConfigEntity::getStatus, "ENABLED"));
        if (config == null || config.getApiKeyCipher() == null || config.getApiKeyCipher().isBlank()
            || config.getBaseUrl() == null || !config.getBaseUrl().equals(original.providerConfig().getBaseUrl()))
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_DISABLED, "ANTV AI 4K 服务商未启用、缺少密钥或地址不一致。");
        return new AiModelRoute(original.model(), provider, config, original.adapter());
    }

    private boolean hasEnabledCapability(Long modelId, AiCapability capability) {
        String capabilityCode = capabilityCode(capability);
        return aiModelCapabilityMapper.selectOne(new LambdaQueryWrapper<AiModelCapabilityEntity>()
            .eq(AiModelCapabilityEntity::getModelId, modelId)
            .eq(AiModelCapabilityEntity::getCapability, capabilityCode)
            .eq(AiModelCapabilityEntity::getStatus, "ENABLED")
            .last("limit 1")) != null;
    }

    private AiModelEntity defaultModel(AiCapability capability) {
        String serviceType = capability.modelServiceType();
        String capabilityCode = capabilityCode(capability);
        AiModelEntity model = aiModelMapper.selectOne(new LambdaQueryWrapper<AiModelEntity>()
            .eq(AiModelEntity::getServiceType, serviceType)
            .eq(AiModelEntity::getStatus, "ENABLED")
            .eq(AiModelEntity::getIsDefault, true)
            .inSql(AiModelEntity::getId, "select model_id from ai_model_capability where capability = '" + capabilityCode + "' and status = 'ENABLED'")
            .orderByDesc(AiModelEntity::getSort)
            .last("limit 1"));
        if (model != null) {
            return model;
        }
        return aiModelMapper.selectOne(new LambdaQueryWrapper<AiModelEntity>()
            .eq(AiModelEntity::getServiceType, serviceType)
            .eq(AiModelEntity::getStatus, "ENABLED")
            .inSql(AiModelEntity::getId, "select model_id from ai_model_capability where capability = '" + capabilityCode + "' and status = 'ENABLED'")
            .orderByDesc(AiModelEntity::getSort)
            .orderByDesc(AiModelEntity::getId)
            .last("limit 1"));
    }

    private AiCapability capabilityForServiceType(String serviceType) {
        return switch (serviceType) {
            case "TEXT" -> AiCapability.TEXT;
            case "IMAGE" -> AiCapability.IMAGE;
            case "VIDEO_UNDERSTANDING" -> AiCapability.VIDEO_UNDERSTANDING;
            case "VIDEO" -> AiCapability.VIDEO;
            case "AUDIO", "VOICE" -> AiCapability.AUDIO;
            default -> throw new AiGatewayException(ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型类型不匹配。");
        };
    }

    private String capabilityCode(AiCapability capability) {
        return switch (capability) {
            case TEXT -> "TEXT_GENERATION";
            case IMAGE -> "IMAGE_GENERATION";
            case VIDEO_UNDERSTANDING -> "VIDEO_UNDERSTANDING";
            case VIDEO -> "VIDEO_GENERATION";
            case AUDIO -> "AUDIO_GENERATION";
        };
    }
}

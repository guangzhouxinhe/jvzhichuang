package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class AiVideoRouteIdentity {
    private AiVideoRouteIdentity() {}

    public static String capture(AiModelRoute route) {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            var model=route.model();var provider=route.provider();var config=route.providerConfig();
            Object[] fields={provider.getId(),provider.getCode(),model.getId(),model.getProviderId(),
                model.getModelCode(),model.getConfigJson(),config.getId(),config.getProviderId(),
                config.getBaseUrl(),config.getApiKeyCipher(),config.getExtraConfig()};
            for(Object field:fields) {
                byte[] value=field==null?new byte[0]:field.toString().getBytes(StandardCharsets.UTF_8);
                digest.update(((field==null?-1:value.length)+":").getBytes(StandardCharsets.US_ASCII));
                digest.update(value);
            }
            return "v1:"+HexFormat.of().formatHex(digest.digest());
        } catch(NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static void require(String captured,AiModelRoute route) {
        // Historical routine polling remains compatible; explicit recovery must require evidence separately.
        if(captured!=null && !captured.equals(capture(route)))
            throw new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR,"\u89c6\u9891\u670d\u52a1\u914d\u7f6e\u5df2\u53d8\u5316\uff0c\u539f\u4efb\u52a1\u9700\u6838\u5b9e\u540e\u7ee7\u7eed\u5904\u7406\u3002");
    }
}

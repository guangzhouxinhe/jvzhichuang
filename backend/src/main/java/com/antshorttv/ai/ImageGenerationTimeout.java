package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;

public final class ImageGenerationTimeout {
    public static final int SECONDS = 20 * 60;
    public static final String MESSAGE = "当前上游GPT波动较大，请稍后重试，积分将不予扣除。";

    private ImageGenerationTimeout() {}

    public static AiGatewayException failure(Long callLogId) {
        return new AiGatewayException(ErrorCode.AI_PROVIDER_TIMEOUT, MESSAGE, callLogId);
    }
}

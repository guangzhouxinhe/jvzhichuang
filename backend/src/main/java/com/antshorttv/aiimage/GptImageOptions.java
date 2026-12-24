package com.antshorttv.aiimage;

import com.antshorttv.common.BusinessException;
import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.common.ErrorCode;
import java.util.Map;
import java.util.Set;

public record GptImageOptions(String resolution, String quality) {
    static GptImageOptions forModel(String provider, String code, GptImageOptions options) {
        if (AiModelRouter.ANTV_4K.equals(provider)) {
            if (options != null) options.validate();
            return new GptImageOptions("4K", options == null ? "auto" : options.quality());
        }
        if (options == null || !supported(provider, code)) return null;
        options.validate();
        return options;
    }

    public static boolean supported(String provider, String code) {
        if (AiModelRouter.ANTV_4K.equals(provider)) return code != null && !code.isBlank();
        return "OpenAI".equals(provider) && code != null &&
            Set.of("gpt-image-2", "gpt-image-2.5-flare", "gpt-image-2.5-sunburst").contains(code);
    }

    void validate() {
        if (resolution == null || !Set.of("STANDARD", "2K", "4K").contains(resolution)
            || quality == null || !Set.of("auto", "low", "medium", "high").contains(quality)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不支持的生图分辨率或画质。");
        }
    }

    static GptImageOptions fromBatch(Map<String, Object> row) {
        return row.get("gpt_resolution") == null ? null :
            new GptImageOptions((String) row.get("gpt_resolution"), (String) row.get("gpt_quality"));
    }

    public static String size(String resolution, String ratio) {
        if (resolution == null || "STANDARD".equals(resolution)) return null;
        boolean large = "4K".equals(resolution);
        // Keep the original aspect ratio within the 8,294,400 pixel budget.
        return switch (ratio) {
            case "16:9" -> large ? "3840x2160" : "2048x1152";
            case "9:16" -> large ? "2160x3840" : "1152x2048";
            case "1:1" -> large ? "2880x2880" : "2048x2048";
            case "3:4" -> large ? "2448x3264" : "1536x2048";
            case "4:3" -> large ? "3264x2448" : "2048x1536";
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不支持的生图比例。");
        };
    }

    public static Map<String,String> dimensions(String ratio, String quality, String resolution) {
        return resolution == null ? Map.of("aspectRatio", ratio, "quality", quality)
            : Map.of("aspectRatio", ratio, "quality", quality, "resolution", resolution);
    }
}

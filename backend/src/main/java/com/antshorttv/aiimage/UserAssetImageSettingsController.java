package com.antshorttv.aiimage;

import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.security.CurrentPrincipal;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/asset-image-settings")
public class UserAssetImageSettingsController {
    private final CurrentPrincipal principal;
    private final JdbcTemplate jdbc;
    private final AiModelRouter router;

    public UserAssetImageSettingsController(CurrentPrincipal principal, JdbcTemplate jdbc, AiModelRouter router) {
        this.principal = principal;
        this.jdbc = jdbc;
        this.router = router;
    }

    record Settings(Long modelId, String aspectRatio, String resolution, String quality) {}
    record Model(Long id, String name) {}
    record Result(Settings settings, List<Model> models) {}

    private String availableProvider(Long modelId) {
        try {
            var route = router.route(modelId, "IMAGE");
            String provider = route.provider().getCode();
            return GptImageOptions.supported(provider, route.model().getModelCode()) ? provider : null;
        } catch (AiGatewayException ex) {
            return null;
        }
    }

    @GetMapping
    public ApiResponse<Result> get() {
        Long user = principal.require().userId();
        var settings = jdbc.query("select * from user_asset_image_settings where user_id=?",
            (rs, i) -> new Settings(rs.getObject("model_id", Long.class), rs.getString("aspect_ratio"),
                rs.getString("resolution"), rs.getString("quality")), user)
            .stream().findFirst().orElse(new Settings(null, "ASSET", "STANDARD", "auto"));
        var models = jdbc.query("select id,name from ai_model where service_type='IMAGE' and status='ENABLED' order by sort desc,id desc",
            (rs, i) -> new Model(rs.getLong("id"), rs.getString("name")))
            .stream().filter(model -> availableProvider(model.id()) != null).toList();
        return ApiResponse.success(new Result(settings, models));
    }

    @PutMapping
    public ApiResponse<Settings> save(@RequestBody Settings value) {
        Long user = principal.require().userId();
        new GptImageOptions(value.resolution(), value.quality()).validate();
        String provider = value.modelId() == null ? null : availableProvider(value.modelId());
        if (value.aspectRatio() == null || !Set.of("ASSET","16:9","9:16","1:1","4:3","3:4").contains(value.aspectRatio())
            || value.modelId() != null && provider == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择有效的信计 GPT 模型和画面比例。");
        }
        if (AiModelRouter.ANTV_4K.equals(provider)) {
            value = new Settings(value.modelId(), value.aspectRatio(), "4K", value.quality());
        }
        jdbc.update("""
            insert into user_asset_image_settings(user_id,model_id,aspect_ratio,resolution,quality)
            values(?,?,?,?,?) on duplicate key update model_id=values(model_id),aspect_ratio=values(aspect_ratio),
            resolution=values(resolution),quality=values(quality)
            """, user, value.modelId(), value.aspectRatio(), value.resolution(), value.quality());
        return ApiResponse.success(value);
    }
}

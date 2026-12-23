package com.antshorttv.style;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.platform.PlatformPermissionGuard;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/platform/styles")
public class StyleAdminController {
    private final PlatformPermissionGuard guard;
    private final StyleRevisions styles;

    public StyleAdminController(PlatformPermissionGuard guard, StyleRevisions styles) {
        this.guard = guard;
        this.styles = styles;
    }

    @GetMapping("/{code}")
    public ApiResponse<StyleRevisions.Detail> detail(@PathVariable String code) {
        guard.requireAdministrator();
        return ApiResponse.success(styles.detail(code));
    }

    @PostMapping(consumes = "multipart/form-data")
    public ApiResponse<StyleLibraryResponse> save(@RequestParam Map<String, String> fields,
                                                 @RequestParam(required = false) MultipartFile poster) {
        guard.requireAdministrator();
        return ApiResponse.success(styles.save(fields.get("previous"), fields.get("name"), fields.get("category"),
            fields.getOrDefault("description", ""), new StyleRevisions.Rules(fields.get("common"),
                fields.get("character"), fields.get("scene"), fields.get("prop")), poster));
    }

    @DeleteMapping("/{code}")
    public ApiResponse<Void> delete(@PathVariable String code) {
        guard.requireAdministrator();
        styles.retire(code);
        return ApiResponse.ok();
    }
}

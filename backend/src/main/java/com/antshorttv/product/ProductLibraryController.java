package com.antshorttv.product;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.TenantRequestSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@com.antshorttv.rbac.RequirePermission("MENU:ASSET_LIBRARY")
@RestController
@RequestMapping("/api/product-library")
public class ProductLibraryController {
    private final ProductLibraryService service;
    public ProductLibraryController(ProductLibraryService service) { this.service = service; }
    @GetMapping("/products") public ApiResponse<List<Map<String,Object>>> list(HttpServletRequest r) { return ApiResponse.success(service.list(TenantRequestSupport.tenantId(r))); }
    @PostMapping("/products") public ApiResponse<Map<String,Object>> create(@Valid @RequestBody ProductLibraryRequests.CreateProduct b, HttpServletRequest r) { return ApiResponse.success(service.create(TenantRequestSupport.tenantId(r), b)); }
    @PostMapping("/products/{productId}/skus") public ApiResponse<Map<String,Object>> sku(@PathVariable Long productId, @Valid @RequestBody ProductLibraryRequests.CreateSku b, HttpServletRequest r) { return ApiResponse.success(service.createSku(TenantRequestSupport.tenantId(r), productId, b)); }
    @PostMapping("/products/{productId}/skus/{skuId}/views") public ApiResponse<Map<String,Object>> view(@PathVariable Long productId, @PathVariable Long skuId, @Valid @RequestBody ProductLibraryRequests.SaveView b, HttpServletRequest r) { return ApiResponse.success(service.saveView(TenantRequestSupport.tenantId(r), productId, skuId, b)); }
    @PostMapping("/video-bindings") public ApiResponse<Map<String,Object>> bind(@Valid @RequestBody ProductLibraryRequests.BindVideoTask b, HttpServletRequest r) { return ApiResponse.success(service.bindVideoTask(TenantRequestSupport.tenantId(r), b)); }
}

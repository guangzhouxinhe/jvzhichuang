package com.antshorttv.product;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class ProductLibraryRequests {
    private ProductLibraryRequests() {}
    public record CreateProduct(@NotBlank @Size(max = 160) String name, @Size(max = 4000) String description) {}
    public record CreateSku(@NotBlank @Size(max = 80) String skuCode, @NotBlank @Size(max = 160) String name, @Size(max = 4000) String description) {}
    public record SaveView(@NotBlank String viewType, @NotBlank String sessionToken) {}
    public record BindVideoTask(@NotNull Long projectId, @NotNull Long taskId, @NotNull Long storyboardId, @NotNull Long productId, @NotNull Long skuId) {}
}

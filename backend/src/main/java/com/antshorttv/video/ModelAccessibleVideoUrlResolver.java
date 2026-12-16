package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.storage.ObjectStorageService;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ModelAccessibleVideoUrlResolver {
    private com.antshorttv.avatar.ArkImageSourceIdentity imageSources;
    @org.springframework.beans.factory.annotation.Autowired
    void setImageSources(com.antshorttv.avatar.ArkImageSourceIdentity sources) {this.imageSources=sources;}
    private final ObjectStorageService objectStorageService;
    private final Duration validity;

    public ModelAccessibleVideoUrlResolver(
        ObjectStorageService objectStorageService,
        @Value("${ai.video.task-timeout-minutes:20}") int taskTimeoutMinutes
    ) {
        this.objectStorageService = objectStorageService;
        this.validity = Duration.ofMinutes(taskTimeoutMinutes + 30L);
    }

    public String resolve(String storagePath) {
        URI uri = parse(storagePath);
        if (uri.isAbsolute()) {
            validateHttpUrl(uri);
            return uri.toString();
        }
        String key = storagePath.startsWith("/") ? storagePath.substring(1) : storagePath;
        return objectStorageService.modelAccessUrl(key, validity);
    }

    public com.fasterxml.jackson.databind.JsonNode refreshSnapshotUrls(com.fasterxml.jackson.databind.JsonNode original) {
        return refreshSnapshotUrls(original,null,null);
    }

    public com.fasterxml.jackson.databind.JsonNode refreshSnapshotUrls(com.fasterxml.jackson.databind.JsonNode original,
        Long tenant,Long project) {
        com.fasterxml.jackson.databind.JsonNode snapshot=original.deepCopy();
        for(var item:snapshot.path("references")) {
            String path=item.path("objectStoragePath").asText("");
            if(!path.isBlank() && item.path("providerAssetId").asText("").isBlank()) {
                requireSource(item,tenant,project,path);
                ((com.fasterxml.jackson.databind.node.ObjectNode)item).put("providerUrl",resolve(path));
                requireSource(item,tenant,project,path);
            }
        }
        return snapshot;
    }

    private void requireSource(com.fasterxml.jackson.databind.JsonNode item,Long tenant,Long project,String path) {
        if(!item.hasNonNull("sourceDescriptor"))return;
        if(imageSources==null || tenant==null)
            throw new com.antshorttv.avatar.ArkImageSourceIdentity.SourceChanged();
        imageSources.requireDescriptor(tenant,project,
            path.startsWith("/")?path.substring(1):path,item.path("sourceDescriptor").toString());
    }

    private URI parse(String value) {
        try {
            return URI.create(value);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频访问地址不合法。");
        }
    }

    private void validateHttpUrl(URI uri) {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频访问地址必须是 HTTP 或 HTTPS。");
        }
        String query = uri.getRawQuery() == null ? "" : uri.getRawQuery().toLowerCase();
        if (query.contains("api_key=") || query.contains("access_key=") || query.contains("secret_key=")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频访问地址不能包含服务商凭据。");
        }
    }
}

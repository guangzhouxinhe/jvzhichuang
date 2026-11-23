package com.antshorttv.storage;

import java.net.URI;
import org.springframework.stereotype.Component;

/** Converts only known project-media origins back to the existing permission-checked route. */
@Component
public class LegacyMediaUrlResolver {
    private final ObjectStorageProperties properties;

    public LegacyMediaUrlResolver(ObjectStorageProperties properties) { this.properties = properties; }

    public String resolve(String value) {
        if (!properties.isCosDelivery() || value == null) return value;
        try {
            URI uri = URI.create(value);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() != -1) return value;
            String cosHost = "%s.cos.%s.myqcloud.com".formatted(properties.getBucket(), properties.getRegion());
            String cdnHost = properties.getCdnDomain() == null ? null : URI.create(properties.getCdnDomain()).getHost();
            if (!uri.getHost().equalsIgnoreCase(cosHost)
                && (cdnHost == null || !uri.getHost().equalsIgnoreCase(cdnHost))) return value;
            String path = uri.getPath();
            // Keep tenant/project authorization in MaterialFileController; never sign arbitrary absolute URLs here.
            if (path == null || !path.matches("/materials/[1-9][0-9]*/[1-9][0-9]*/.+")
                || path.contains("%")) return value;
            new ObjectStorageKeyFactory().objectKey(path.substring(1));
            return new URI(null, null, path, null).toASCIIString();
        } catch (Exception ignored) {
            // Unknown legacy records remain visible for migration inventory, without broad host rewriting.
            return value;
        }
    }
}

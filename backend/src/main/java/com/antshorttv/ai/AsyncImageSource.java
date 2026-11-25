package com.antshorttv.ai;

import java.net.URI;
import java.util.Set;

/** Validate against trusted route configuration, never infer trust from a returned image URL. */
public record AsyncImageSource(String bucket, String region, String prefix) {
    public AsyncImageSource {
        if (bucket == null || !bucket.matches("[a-z0-9][a-z0-9-]*-[0-9]+")
            || region == null || !region.matches("[a-z]+-[a-z]+(?:-[a-z]+)?")
            || prefix == null || !prefix.matches("(?:[A-Za-z0-9_-]+/)+")) {
            throw new IllegalArgumentException("请配置有效的异步图片源桶、地域和前缀。");
        }
    }

    public String key(String url, String taskId, int index) {
        if (taskId == null || !taskId.matches("imgtask_[0-9a-f]{32}") || index < 0 || index > 3)
            throw new IllegalArgumentException("异步图片任务或序号无效。");
        URI uri = URI.create(url);
        String host = bucket + ".cos." + region + ".myqcloud.com";
        String expected = "/" + prefix + taskId + "-" + index + ".";
        if (!"https".equals(uri.getScheme()) || !host.equals(uri.getHost()) || uri.getPort() != -1
            || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
            || uri.getRawPath() == null || !uri.getRawPath().startsWith(expected)
            || !Set.of("png", "jpeg", "jpg", "webp").contains(uri.getRawPath().substring(expected.length()))) {
            throw new IllegalArgumentException("异步图片地址不属于配置的源桶与任务。");
        }
        return uri.getRawPath().substring(1);
    }
}

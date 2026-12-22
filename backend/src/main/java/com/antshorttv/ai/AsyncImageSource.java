package com.antshorttv.ai;

import java.net.URI;
import java.util.Set;

/** Validate against trusted route configuration, never infer trust from a returned image URL. */
public record AsyncImageSource(String bucket, String region, String prefix) {
    static final String AGCLOUD_PREFIX = "materials/agcloud-generated/";
    static final String GPTPROTO_PREFIX = "materials/gptproto-generated/";
    public AsyncImageSource {
        if (bucket == null || !bucket.matches("[a-z0-9][a-z0-9-]*-[0-9]+")
            || region == null || !region.matches("[a-z]+-[a-z]+(?:-[a-z]+)?")
            || prefix == null || !prefix.matches("(?:[A-Za-z0-9_-]+/)+")) {
            throw new IllegalArgumentException("请配置有效的异步图片源桶、地域和前缀。");
        }
    }

    public String key(String url, String taskId, int index) {
        boolean agcloud = prefix.matches(AGCLOUD_PREFIX + "[1-9][0-9]*/");
        boolean proto = prefix.matches(GPTPROTO_PREFIX + "[1-9][0-9]*/");
        if (taskId == null || !(proto ? GptProtoImageAdapter.validId(taskId)
            : agcloud ? AgCloudAsyncImageProtocol.validId(taskId) : taskId.matches("imgtask_[0-9a-f]{32}"))
            || index < 0 || index > 3)
            throw new IllegalArgumentException("异步图片任务或序号无效。");
        URI uri = URI.create(url);
        String host = bucket + ".cos." + region + ".myqcloud.com";
        String expected = "/" + prefix + taskId + "-" + index + (agcloud || proto ? "/original." : ".");
        if (!"https".equals(uri.getScheme()) || !host.equals(uri.getHost()) || uri.getPort() != -1
            || uri.getRawUserInfo() != null || !signatureQuery(uri.getRawQuery()) || uri.getRawFragment() != null
            || uri.getRawPath() == null || !uri.getRawPath().startsWith(expected)
            || !Set.of("png", "jpeg", "jpg", "webp").contains(uri.getRawPath().substring(expected.length()))) {
            throw new IllegalArgumentException("异步图片地址不属于配置的源桶与任务。");
        }
        return uri.getRawPath().substring(1);
    }

    private boolean signatureQuery(String query) {
        if (query == null) return true;
        // Gateway presigning is irrelevant to CopyObject: accept only known signature fields, never forward them.
        Set<String> allowed=Set.of("X-Amz-Algorithm","X-Amz-Checksum-Mode","X-Amz-Credential","X-Amz-Date",
            "X-Amz-Expires","X-Amz-SignedHeaders","X-Amz-Signature","X-Amz-Security-Token","x-id");
        var seen=new java.util.HashSet<String>();
        for(String part:query.split("&",-1)) {
            int separator=part.indexOf('=');
            if(separator<=0 || !allowed.contains(part.substring(0,separator)) || !seen.add(part.substring(0,separator))) return false;
        }
        return seen.contains("X-Amz-Signature");
    }
}

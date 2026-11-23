package com.antshorttv.storage;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;

class LegacyMediaUrlResolverTest {
    @Test
    void recognizedProjectMediaReturnsToAuthorizedRouteWithoutOldSignature() {
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        var resolver = new LegacyMediaUrlResolver(properties);
        assertThat(resolver.resolve("https://antvcdn.aixmax.cn/materials/11/22/a%20b.png?sign=expired"))
            .isEqualTo("/materials/11/22/a%20b.png");
        assertThat(resolver.resolve("https://antv-1418200553.cos.ap-guangzhou.myqcloud.com/materials/11/22/a.png?sign=expired"))
            .isEqualTo("/materials/11/22/a.png");
    }

    @Test
    void rejectsUnrecognizedOriginsAndUnsafeOrUnroutablePaths() {
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        var resolver = new LegacyMediaUrlResolver(properties);
        for (String url : new String[] {
            "https://other.example/materials/11/22/a.png",
            "https://antvcdn.aixmax.cn.evil.example/materials/11/22/a.png",
            "https://user@antvcdn.aixmax.cn/materials/11/22/a.png",
            "https://antvcdn.aixmax.cn:8080/materials/11/22/a.png",
            "https://antvcdn.aixmax.cn/materials/11/22/../a.png",
            "https://antvcdn.aixmax.cn/materials/11/22/%252e%252e/a.png",
            "https://antvcdn.aixmax.cn/system/a.png"
        }) assertThat(resolver.resolve(url)).isEqualTo(url);
        properties.setDeliveryMode("cdn");
        String legacy = "https://antvcdn.aixmax.cn/materials/11/22/a.png?sign=old";
        assertThat(resolver.resolve(legacy)).isEqualTo(legacy);
    }
}

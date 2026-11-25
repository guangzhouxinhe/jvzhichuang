package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;

class AsyncImageSourceTest {
    @Test void signedResultUsesOnlyVerifiedObjectPath() {
        String task="imgtask_0123456789abcdef0123456789abcdef";
        var trusted=new AsyncImageSource("source-1234567890","ap-guangzhou","images/");
        String url="https://source-1234567890.cos.ap-guangzhou.myqcloud.com/images/"+task+"-0.png?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Signature=test&x-id=GetObject";
        assertThat(trusted.key(url,task,0)).isEqualTo("images/"+task+"-0.png");
    }
    final String id = "imgtask_0123456789abcdef0123456789abcdef";
    final String host = "source-1234567890.cos.ap-guangzhou.myqcloud.com";
    final AsyncImageSource source = new AsyncImageSource("source-1234567890", "ap-guangzhou", "images/");

    @Test void onlyAcceptsTheConfiguredTaskObject() {
        assertThat(source.key("https://"+host+"/images/"+id+"-0.png", id, 0)).isEqualTo("images/"+id+"-0.png");
        for (String url : new String[]{"http://"+host+"/images/"+id+"-0.png",
            "https://"+host+".evil.test/images/"+id+"-0.png", "https://"+host+"/images/"+id+"-1.png",
            "https://"+host+"/images/%2e%2e/"+id+"-0.png", "https://"+host+"/images/"+id+"-0.png?redirect=evil"}) {
            assertThatThrownBy(() -> source.key(url, id, 0)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void refusesExampleFallbackAndInvalidPrefix() {
        assertThatThrownBy(() -> new AsyncImageSource("", "ap-guangzhou", "images/")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AsyncImageSource("source-1234567890", "ap-guangzhou", "../images/")).isInstanceOf(IllegalArgumentException.class);
    }
}

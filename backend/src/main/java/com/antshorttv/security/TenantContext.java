package com.antshorttv.security;

public record TenantContext(
    Long userId,
    Long tenantId,
    Long memberId,
    String memberType
) {
    public static TenantContext platformReader(Long userId, Long tenantId) {
        return new TenantContext(userId, tenantId, null, "PLATFORM_READER");
    }

    public boolean isPlatformReader() {
        return "PLATFORM_READER".equals(memberType);
    }
}

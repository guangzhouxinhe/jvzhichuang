package com.antshorttv.security;

import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.member.MemberStatus;
import com.antshorttv.member.MemberType;
import com.antshorttv.member.TenantMemberEntity;
import com.antshorttv.member.TenantMemberMapper;
import com.antshorttv.platform.PlatformAuthorizationService;
import com.antshorttv.tenant.TenantEntity;
import com.antshorttv.tenant.TenantMapper;
import com.antshorttv.tenant.TenantStatus;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class TenantContextResolver {

    private static final Pattern PROJECT_PREVIEW = Pattern.compile(
        "/api/projects/\\d+/(?:cover|(?:ai-image-results|ai-video-results|shot-compose-results|"
            + "episode-video-versions|audio-assets|ai-voice-results)/\\d+/(?:display|thumbnail|cover|playback))");
    private static final Pattern TASK_QUEUE_READ = Pattern.compile(
        "(?:/summary|/[A-Z_]+:\\d+(?:/children|/content(?:/[^/]+)?)?)?");

    private final TenantMapper tenantMapper;
    private final TenantMemberMapper tenantMemberMapper;
    private final CurrentPrincipal currentPrincipal;
    private final PlatformAuthorizationService platformAuthorization;

    public TenantContextResolver(
        TenantMapper tenantMapper,
        TenantMemberMapper tenantMemberMapper,
        CurrentPrincipal currentPrincipal,
        PlatformAuthorizationService platformAuthorization
    ) {
        this.tenantMapper = tenantMapper;
        this.tenantMemberMapper = tenantMemberMapper;
        this.currentPrincipal = currentPrincipal;
        this.platformAuthorization = platformAuthorization;
    }

    public TenantContext requireActiveMember(Long tenantId) {
        var currentUser = currentPrincipal.require();
        TenantEntity tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || tenant.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该创作团队。");
        }
        if (TenantStatus.DISABLED.name().equals(tenant.getStatus())) {
            throw new BusinessException(ErrorCode.TENANT_DISABLED, "当前创作团队已被停用，暂时无法进入。");
        }

        TenantMemberEntity member = tenantMemberMapper.selectByTenantIdAndUserId(tenantId, currentUser.userId());
        if ((member == null || !MemberStatus.ACTIVE.name().equals(member.getStatus()))
            && TenantStatus.ACTIVE.name().equals(tenant.getStatus())
            && canReadSelectedWorkspace(currentUser, tenantId)) {
            return TenantContext.platformReader(currentUser.userId(), tenantId);
        }
        if (member == null) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该创作团队。");
        }
        if (!MemberStatus.ACTIVE.name().equals(member.getStatus())) {
            throw new BusinessException(ErrorCode.MEMBER_REMOVED, "你已不再是该创作团队成员。");
        }
        return new TenantContext(currentUser.userId(), tenantId, member.getId(), member.getMemberType());
    }

    private boolean canReadSelectedWorkspace(AuthenticatedUser user, Long tenantId) {
        if (user.impersonation() != null
            || !(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return false;
        }
        var request = attributes.getRequest();
        if (!"GET".equals(request.getMethod())) return false;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String header = request.getHeader(RequestTenantContextResolver.TENANT_HEADER);
        String tasks = "/api/tenants/" + tenantId + "/production-tasks";
        boolean teamRead = tenantId.toString().equals(header) && (
            "/api/projects".equals(path)
            || (path.startsWith("/api/projects/") && !path.endsWith("/download-file"))
            || (path.startsWith(tasks) && TASK_QUEUE_READ.matcher(path.substring(tasks.length())).matches())
        );
        // Native media requests have no tenant header. Delivery services resolve the tenant from the resource.
        return (teamRead || (header == null && PROJECT_PREVIEW.matcher(path).matches()))
            && platformAuthorization.roleCodes(user.userId()).contains("PLATFORM_ADMIN");
    }

    public TenantContext requireOwner(Long tenantId) {
        TenantContext context = requireActiveMember(tenantId);
        if (!MemberType.OWNER.name().equals(context.memberType())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅团队所有者可执行该操作。");
        }
        return context;
    }
}

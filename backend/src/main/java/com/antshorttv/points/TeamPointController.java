package com.antshorttv.points;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.security.TenantContextResolver;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class TeamPointController {

    private final TeamPointService teamPointService;
    private final AiPointSettlementService settlementService;
    private final TenantContextResolver tenantContextResolver;

    public TeamPointController(
        TeamPointService teamPointService,
        AiPointSettlementService settlementService,
        TenantContextResolver tenantContextResolver
    ) {
        this.teamPointService = teamPointService;
        this.settlementService = settlementService;
        this.tenantContextResolver = tenantContextResolver;
    }

    @GetMapping("/tenants/{tenantId}/points/account")
    public ApiResponse<TeamPointAccountResponse> account(@PathVariable Long tenantId) {
        return ApiResponse.success(teamPointService.account(tenantId));
    }

    @GetMapping("/tenants/{tenantId}/points/transactions")
    public ApiResponse<TeamPointTransactionPageResponse> transactions(
        @PathVariable Long tenantId,
        @RequestParam(defaultValue = "1") Integer current,
        @RequestParam(defaultValue = "20") Integer pageSize,
        @RequestParam(required = false) TeamPointTransactionType transactionType
    ) {
        return ApiResponse.success(teamPointService.transactions(tenantId, current, pageSize, transactionType));
    }

    @GetMapping("/tenants/{tenantId}/points/report")
    public ApiResponse<TeamPointService.Report> report(@PathVariable Long tenantId,
        @RequestParam(required=false) java.time.LocalDate from, @RequestParam(required=false) java.time.LocalDate to,
        @RequestParam(defaultValue="false") boolean mine, @RequestParam(defaultValue="ALL") String state,
        @RequestParam(defaultValue="member") String dimension, @RequestParam(required=false) Long member,
        @RequestParam(required=false) Long project, @RequestParam(defaultValue="1") int page) {
        return ApiResponse.success(teamPointService.report(tenantId,from,to,mine,state,dimension,member,project,page));
    }

    @GetMapping("/tenants/{tenantId}/points/reviews")
    public ApiResponse<TeamPointService.Reviews> reviews(@PathVariable Long tenantId,
        @RequestParam(defaultValue="ALL") String source, @RequestParam(defaultValue="1") int page) {
        return ApiResponse.success(teamPointService.reviews(tenantId, source, page));
    }

    @GetMapping("/tenants/{tenantId}/points/reconciliation")
    public ApiResponse<AiPointReconciliation> reconciliation(@PathVariable Long tenantId) {
        tenantContextResolver.requireActiveMember(tenantId);
        return ApiResponse.success(settlementService.reconcile(tenantId));
    }
}

package com.antshorttv.project;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class ProjectProductionAdmission {
    private ProjectProductionAdmission() {}

    // Call before locking the operation's domain row; the project lock must survive the send declaration.
    public static void lockWritable(JdbcTemplate jdbc, long tenantId, long projectId) {
        if (!lockAndCheckWritable(jdbc, tenantId, projectId)) {
            throw new BusinessException(ErrorCode.PROJECT_ARCHIVED, "项目已归档或删除，不能发起新的生产任务。");
        }
    }

    public static boolean lockAndCheckWritable(JdbcTemplate jdbc, long tenantId, long projectId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Project production admission requires a transaction.");
        }
        var statuses = jdbc.queryForList("select status from project where id=? and tenant_id=? and deleted_at is null for update",
            String.class, projectId, tenantId);
        return !statuses.isEmpty() && !ProjectStatus.ARCHIVED.name().equals(statuses.get(0));
    }
}

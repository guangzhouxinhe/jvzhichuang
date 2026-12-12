package com.antshorttv.workflowagent.run;

public record WorkflowAgentSkillSnapshot(
    String code,
    String name,
    String revision,
    String content,
    String scope,
    Long tenantId,
    String templateCode
) {
    public WorkflowAgentSkillSnapshot {
        scope = scope == null ? "SYSTEM" : scope;
        templateCode = templateCode == null || templateCode.isBlank() ? code : templateCode;
    }

    public WorkflowAgentSkillSnapshot(String code, String name, String revision, String content) {
        this(code, name, revision, content, "SYSTEM", null, code);
    }

    public WorkflowAgentSkillSnapshot(String code, String name, String revision, String content,
        String scope, Long tenantId) {
        this(code, name, revision, content, scope, tenantId, code);
    }
}

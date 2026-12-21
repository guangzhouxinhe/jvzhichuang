package com.antshorttv.workflowagent.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.antshorttv.support.RegistrationTestSupport;
import com.antshorttv.support.SessionTestSupport;
import com.antshorttv.workflowagent.agent.StoryboardAgentBootstrap;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class TenantWorkflowSkillControllerTest extends RegistrationTestSupport {
    @org.springframework.test.context.DynamicPropertySource
    static void isolatedSkills(org.springframework.test.context.DynamicPropertyRegistry registry) throws Exception {
        Path root = Files.createTempDirectory("tenant-storyboard-skills-").toRealPath();
        Path source = Path.of("skills");
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path target = root.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(target);
                else Files.copy(path, target);
            }
        }
        registry.add("ai.workflow-agent.skill-root", () -> root.toString());
    }
    private static final String PLANNING = "short-drama-storyboard-production";
    private static final AtomicLong MOBILE = new AtomicLong(13800004000L);
    @Autowired MockMvc mvc;
    @Autowired FileSkillRepository files;
    @Autowired WorkflowSkillService skills;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.antshorttv.rbac.RbacService rbac;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void seedSystemSkills() throws Exception {
        for (String code : StoryboardAgentBootstrap.SKILLS) {
            if (!files.exists(code)) files.create(code, Files.readString(Path.of("skills", code, "SKILL.md")));
        }
    }

    @Test
    void tenantCatalogRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/tenants/1/workflow-skills")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tenants/1/workflow-skills/" + PLANNING + "/template"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void managerCreatesIndependentTenantCopyFromLatestSystemTemplate() throws Exception {
        Actor owner = actor(null);
        WorkflowSkillView original = skills.detail(PLANNING);
        String latest = original.content() + "\n系统新发布的完整规则与素材占位说明\n";
        try {
            files.update(PLANNING, latest, original.revision());
            mvc.perform(get(path(owner) + "/" + PLANNING + "/template")
                    .with(SessionTestSupport.authenticated(owner.credential())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content", is(latest)))
                .andExpect(jsonPath("$.data.name", is(original.name())))
                .andExpect(jsonPath("$.data.description", is(original.description())));
            mvc.perform(get(path(owner)).with(SessionTestSupport.authenticated(owner.credential())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()", is(0)));
            mvc.perform(get(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential())))
                .andExpect(status().isNotFound());
            String edited = latest + "\n租户在系统规则基础上的修改\n";
            mvc.perform(put(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "content", edited, "expectedRevision", TenantWorkflowSkillService.NEW_REVISION))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content", is(edited)))
                .andExpect(jsonPath("$.data.scope", is("TENANT")))
                .andExpect(jsonPath("$.data.priority", is(200)));
            assertThat(skills.detail(PLANNING).content()).isEqualTo(latest);
        } finally {
            files.update(PLANNING, original.content(), skills.detail(PLANNING).revision());
        }
    }

    @Test
    void ownerCustomizesUnifiedSkillWithTenantIsolationAndAudit() throws Exception {
        Actor a = actor(null), b = actor(null);
        String system = skills.detail(PLANNING).content();
        String first = save(a, PLANNING, "团队甲强调动作节奏", TenantWorkflowSkillService.NEW_REVISION);
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, a.tenantId(), PLANNING).content())
            .contains("团队甲强调动作节奏");
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, b.tenantId(), PLANNING)).isNull();
        assertThat(skills.findTenantOverride("short-drama-episode-summary", a.tenantId(), PLANNING)).isNull();
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, a.tenantId(), "short-drama-analysis-foundation")).isNull();
        assertThat(skills.detail(PLANNING).content()).isEqualTo(system);
        assertThat(jdbc.queryForObject("select updated_by from tenant_workflow_skill where tenant_id=? and skill_code=?",
            Long.class, a.tenantId(), PLANNING)).isEqualTo(a.userId());
        mvc.perform(get(path(a)).with(SessionTestSupport.authenticated(a.credential()))
                .param("agentCode", StoryboardAgentBootstrap.AGENT_CODE).param("scope", "TENANT"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()", is(1)))
            .andExpect(jsonPath("$.data[0].tenantId", is(a.tenantId().intValue())))
            .andExpect(jsonPath("$.data[0].tenantName", is("团队" + a.userId())));
        mvc.perform(get(path(b) + "/" + PLANNING).with(SessionTestSupport.authenticated(b.credential())))
            .andExpect(status().isNotFound());
        mvc.perform(get(path(a)).with(SessionTestSupport.authenticated(a.credential())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()", is(1)))
            .andExpect(jsonPath("$.data[0].scope", is("TENANT")))
            .andExpect(jsonPath("$.data[0].priority", is(200)));
        mvc.perform(get(path(a)).param("scope", "SYSTEM").with(SessionTestSupport.authenticated(a.credential())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()", is(0)));
        mvc.perform(get(path(a) + "/short-drama-analysis-foundation").with(SessionTestSupport.authenticated(a.credential())))
            .andExpect(status().isForbidden());
        mvc.perform(delete(path(a) + "/" + PLANNING).with(SessionTestSupport.authenticated(a.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("expectedRevision", first))))
            .andExpect(status().isOk());
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, a.tenantId(), PLANNING)).isNull();
    }

    @Test
    void ordinaryMembersCanReadButOnlyActiveAdminsCanMutateAndForeignMembersAreDenied() throws Exception {
        Actor owner = actor(null), member = actor(null);
        mvc.perform(get(path(owner)).with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        mvc.perform(get(path(owner) + "/" + PLANNING + "/template")
                .with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        jdbc.update("""
            insert into tenant_member (tenant_id,user_id,member_type,status,joined_at,created_at,updated_at)
            values (?,?,'MEMBER','ACTIVE',now(),now(),now())
            """, owner.tenantId(), member.userId());
        Long memberId = jdbc.queryForObject("select id from tenant_member where tenant_id=? and user_id=?",
            Long.class, owner.tenantId(), member.userId());
        Actor inTeam = new Actor(member.credential(), member.userId(), owner.tenantId());
        mvc.perform(get(path(inTeam)).with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        jdbc.update("insert into member_role(member_id,role_id,created_at) select ?,id,now() from `role` where tenant_id=? and code='MEMBER'", memberId, owner.tenantId());
        mvc.perform(get(path(inTeam) + "/" + PLANNING + "/template")
                .with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        mvc.perform(get(path(inTeam)).with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        mvc.perform(put(path(inTeam) + "/" + PLANNING).with(SessionTestSupport.authenticated(member.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(payload("denied", skills.detail(PLANNING).revision())))
            .andExpect(status().isForbidden());
        mvc.perform(delete(path(inTeam) + "/" + PLANNING).with(SessionTestSupport.authenticated(member.credential()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedRevision\":\"x\"}"))
            .andExpect(status().isForbidden());
        jdbc.update("insert into role_permission(role_id,permission_id,created_at) select r.id,p.id,now() from `role` r join permission p on p.code='MENU:TENANT_WORKFLOW_SKILLS_MANAGE' where r.tenant_id=? and r.code='MEMBER'", owner.tenantId());
        String created = save(inTeam, PLANNING, "团队维护员新增", TenantWorkflowSkillService.NEW_REVISION);
        String edited = save(inTeam, PLANNING, "团队维护员编辑", created);
        mvc.perform(delete(path(inTeam) + "/" + PLANNING).with(SessionTestSupport.authenticated(member.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("expectedRevision", edited))))
            .andExpect(status().isOk());
        jdbc.update("delete from role_permission where role_id=(select id from `role` where tenant_id=? and code='MEMBER') and permission_id=(select id from permission where code='MENU:TENANT_WORKFLOW_SKILLS_MANAGE')", owner.tenantId());
        jdbc.update("""
            insert into member_role(member_id,role_id,created_at)
            select ?, id, now() from `role` where tenant_id=? and code='ADMIN'
            """, memberId, owner.tenantId());
        String teamRevision = save(inTeam, PLANNING, "管理员定制", TenantWorkflowSkillService.NEW_REVISION);
        mvc.perform(get(path(inTeam) + "/" + PLANNING + "/template")
                .with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.content", is(skills.detail(PLANNING).content())));
        jdbc.update("update `role` set status='DISABLED' where tenant_id=? and code='ADMIN'", owner.tenantId());
        mvc.perform(get(path(inTeam) + "/" + PLANNING + "/template")
                .with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        mvc.perform(put(path(inTeam) + "/" + PLANNING).with(SessionTestSupport.authenticated(member.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(payload("denied", teamRevision)))
            .andExpect(status().isForbidden());
        mvc.perform(get(path(inTeam) + "/" + PLANNING).with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().isForbidden());
        jdbc.update("update tenant_member set status='REMOVED' where id=?", memberId);
        mvc.perform(get(path(inTeam) + "/" + PLANNING + "/template")
                .with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().is4xxClientError());
        mvc.perform(get(path(inTeam)).with(SessionTestSupport.authenticated(member.credential())))
            .andExpect(status().is4xxClientError());
    }

    @Test
    void tenantCanCustomizeBothVersionsWithoutMixingTheirContent() throws Exception {
        Actor owner = actor(null);
        String v2 = com.antshorttv.project.StoryboardSkillVersion.V2.skillCode();
        mvc.perform(get(path(owner) + "/" + v2 + "/template")
                .with(SessionTestSupport.authenticated(owner.credential())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.name", is("分镜技能2.0")));
        save(owner, PLANNING, "旧版专属规则", TenantWorkflowSkillService.NEW_REVISION);
        save(owner, v2, "新版专属规则", TenantWorkflowSkillService.NEW_REVISION);
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, owner.tenantId(), v2).content())
            .contains("新版专属规则").doesNotContain("旧版专属规则");
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, owner.tenantId(), PLANNING).content())
            .contains("旧版专属规则").doesNotContain("新版专属规则");
    }

    @Test
    void rejectsProtectedSkillsStaleWritesAndInvalidDocuments() throws Exception {
        Actor owner = actor(null);
        for (String code : new String[] {"short-drama-analysis-foundation", "short-drama-storyboard-material-reference", "short-drama-storyboard-planning", "short-drama-seedance-video-prompt", "custom-guide"}) {
            mvc.perform(get(path(owner) + "/" + code + "/template")
                    .with(SessionTestSupport.authenticated(owner.credential())))
                .andExpect(status().isForbidden());
            mvc.perform(put(path(owner) + "/" + code).with(SessionTestSupport.authenticated(owner.credential()))
                    .contentType(MediaType.APPLICATION_JSON).content(payload("invalid scope", "revision")))
                .andExpect(status().isForbidden());
        }
        String originalRevision = skills.detail(PLANNING).revision();
        String revision = save(owner, PLANNING, "first", TenantWorkflowSkillService.NEW_REVISION);
        for (String stale : new String[] {originalRevision, "wrong", TenantWorkflowSkillService.NEW_REVISION}) {
            mvc.perform(put(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
                    .contentType(MediaType.APPLICATION_JSON).content(payload("stale", stale)))
                .andExpect(status().isConflict());
            mvc.perform(delete(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("expectedRevision", stale))))
                .andExpect(status().isConflict());
        }
        mvc.perform(put(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("content", "broken", "expectedRevision", revision))))
            .andExpect(status().isBadRequest());
        assertThat(skills.findTenantOverride(StoryboardAgentBootstrap.AGENT_CODE, owner.tenantId(), PLANNING).revision()).isEqualTo(revision);
    }

    @Test
    void platformCatalogCanFilterTenantRowsWithoutGrantingTenantEdit() throws Exception {
        Actor owner = actor(null), admin = actor("13800000999");
        save(owner, PLANNING, "平台只读检查", TenantWorkflowSkillService.NEW_REVISION);
        mvc.perform(delete("/api/platform/ai/workflow-skills/" + PLANNING)
                .with(SessionTestSupport.authenticated(admin.credential())))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode", is("WORKFLOW_SKILL_IN_USE")));
        mvc.perform(get("/api/platform/ai/workflow-skills").with(SessionTestSupport.authenticated(admin.credential()))
                .param("scope", "TENANT").param("agentCode", StoryboardAgentBootstrap.AGENT_CODE)
                .param("tenantId", owner.tenantId().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()", is(1)))
            .andExpect(jsonPath("$.data[0].scope", is("TENANT")));
        mvc.perform(put(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(admin.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(payload("denied", "x")))
            .andExpect(status().isForbidden());
        jdbc.update("update tenant set status='DISABLED' where id=?", owner.tenantId());
        mvc.perform(get(path(owner)).with(SessionTestSupport.authenticated(owner.credential())))
            .andExpect(status().is4xxClientError());
    }

    @Test
    void assetSchemeUsesTeamCopyWithoutChangingSystemContractOrOtherTeams() throws Exception {
        Actor owner = actor(null), other = actor(null);
        String code = AssetExtractionSkillService.LIVE_ACTION;
        String system = skills.detail(code).content();
        mvc.perform(get(path(owner) + "/templates").with(SessionTestSupport.authenticated(owner.credential())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.code == '" + code + "')].code").isNotEmpty());
        String body = json.writeValueAsString(Map.of("content", system + "\n团队专属资产识别规则\n",
            "expectedRevision", "NEW"));
        String response = mvc.perform(put(path(owner) + "/" + code)
                .with(SessionTestSupport.authenticated(owner.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String revision = json.readTree(response).path("data").path("revision").asText();
        assertThat(skills.detail(code).content()).isEqualTo(system);
        assertThat(skills.findTenantOverride(AssetExtractionSkillService.AGENT, owner.tenantId(), code)
            .content()).contains("团队专属资产识别规则");
        assertThat(skills.findTenantOverride(AssetExtractionSkillService.AGENT, other.tenantId(), code)).isNull();
        assertThat(skills.findTenantOverride("short-drama-storyboard", owner.tenantId(), code)).isNull();
        mvc.perform(get(path(owner)).param("agentCode", AssetExtractionSkillService.AGENT)
                .with(SessionTestSupport.authenticated(owner.credential())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()", is(1)));
        mvc.perform(put(path(owner) + "/" + code).with(SessionTestSupport.authenticated(owner.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isConflict());
        mvc.perform(put(path(owner) + "/" + code).with(SessionTestSupport.authenticated(owner.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "content", system.replace("prompt-contract: complete", "prompt-contract: legacy"),
                    "expectedRevision", revision))))
            .andExpect(status().isBadRequest());
        mvc.perform(delete(path(owner) + "/" + code).with(SessionTestSupport.authenticated(owner.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("expectedRevision", revision))))
            .andExpect(status().isOk());
        assertThat(skills.findTenantOverride(AssetExtractionSkillService.AGENT, owner.tenantId(), code)).isNull();
    }

    @Autowired AssetExtractionSkillService choices;
    @Autowired com.antshorttv.workflowagent.run.WorkflowAgentRunner runner;

    @Test
    void newStoryboardVariantFreezesWithoutLegacySaveContract() throws Exception {
        Actor owner = actor(null);
        String content = "---\nname: 自由分镜\ndescription: 自由创作\n---\n[机位] 在 [站位] 前，保留 [声音]。";
        var response = mvc.perform(post(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("content", content, "expectedRevision", "NEW"))))
            .andExpect(status().isOk()).andReturn().getResponse();
        String code = json.readTree(response.getContentAsByteArray()).path("data").path("code").asText();
        assertThat(code).startsWith("variant-free-");
        jdbc.update("insert into project(tenant_id,name,code,owner_id,status,created_by,created_at,updated_at,storyboard_team_skill) values (?,'自由版','FREEFORM',?,'ACTIVE',?,now(),now(),?)",
            owner.tenantId(), owner.userId(), owner.userId(), "team:" + code);
        Long project = jdbc.queryForObject("select id from project where tenant_id=? and code='FREEFORM'", Long.class, owner.tenantId());
        var plan = runner.freezeFormal("short-drama-storyboard", owner.tenantId(), project);
        assertThat(StoryboardPromptLayout.resolve(plan.skillSnapshots()).freeform()).isTrue();
        assertThat(plan.skillSnapshots()).noneMatch(s -> s.code().equals("short-drama-storyboard-save-contract"));
    }

    @Test
    void projectExplicitlySelectsOneVariantAndFrozenRulesSurviveDeletion() throws Exception {
        Actor a = actor(null), b = actor(null);
        String base = AssetExtractionSkillService.LIVE_ACTION;
        String content = skills.detail(base).content();
        String key = null, revision = null;
        for (int i = 0; i < 2; i++) {
            var result = mvc.perform(post(path(a) + "/" + base).with(SessionTestSupport.authenticated(a.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("content", content + "\nTEAM_ONLY_" + i, "expectedRevision", "NEW"))))
                .andExpect(status().isOk()).andReturn();
            var data = json.readTree(result.getResponse().getContentAsByteArray()).path("data");
            assertThat(data.path("code").asText()).isNotEqualTo(key);
            key = data.path("code").asText(); revision = data.path("revision").asText();
        }
        String ref = "team:" + key;
        assertThat(choices.options(a.tenantId(), false)).extracting(AssetExtractionSkillService.Option::code).contains(ref, base);
        assertThat(choices.options(b.tenantId(), false)).extracting(AssetExtractionSkillService.Option::code).doesNotContain(ref);
        assertThat(choices.options(a.tenantId(), true)).extracting(AssetExtractionSkillService.Option::code).doesNotContain(ref);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> choices.validateAsset(b.tenantId(), ref, false)).hasMessageContaining("不存在");
        var selected = runner.freezeAssetSkill(a.tenantId(), ref);
        assertThat(selected.skillSnapshots()).anyMatch(s -> s.content().contains("TEAM_ONLY_1") && s.scope().equals("TENANT"));
        assertThat(runner.freezeAssetSkill(a.tenantId(), base).skillSnapshots()).noneMatch(s -> s.content().contains("TEAM_ONLY"));
        jdbc.update("insert into project(tenant_id,name,code,owner_id,status,created_by,created_at,updated_at,asset_extraction_skill_code) values (?,'引用项目','EXPLICIT',?,'ACTIVE',?,now(),now(),?)", a.tenantId(),a.userId(),a.userId(),ref);
        String deleteBody = json.writeValueAsString(Map.of("expectedRevision", revision));
        mvc.perform(delete(path(a) + "/" + key).with(SessionTestSupport.authenticated(a.credential())).contentType(MediaType.APPLICATION_JSON).content(deleteBody)).andExpect(status().isConflict());
        jdbc.update("update project set asset_extraction_skill_code=? where tenant_id=? and code='EXPLICIT'", base,a.tenantId());
        mvc.perform(delete(path(a) + "/" + key).with(SessionTestSupport.authenticated(a.credential())).contentType(MediaType.APPLICATION_JSON).content(deleteBody)).andExpect(status().isOk());
        assertThat(selected.skillSnapshots()).anyMatch(s -> s.content().contains("TEAM_ONLY_1"));
    }

    private String save(Actor actor, String code, String body, String revision) throws Exception {
        MvcResult result = mvc.perform(put(path(actor) + "/" + code).with(SessionTestSupport.authenticated(actor.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(payload(body, revision)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.scope", is("TENANT"))).andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.data.revision");
    }

    private String payload(String body, String revision) throws Exception {
        return json.writeValueAsString(Map.of("content", skills.detail(PLANNING).content() + "\n\n" + body, "expectedRevision", revision));
    }

    @Test
    void organizerRequiresMembershipAndCannotReadAnotherTenantsVariant() throws Exception {
        Actor owner = actor(null), other = actor(null);
        String body = payload("", "NEW");
        String saved = mvc.perform(post(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var item = json.readTree(saved).path("data");
        String suffix = "/" + item.path("code").asText() + "/organize-preview";
        String draft = payload("", item.path("revision").asText());
        mvc.perform(post(path(owner) + suffix).with(SessionTestSupport.authenticated(owner.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isOk()).andExpect(jsonPath("$.data.unchanged", is(true)));
        mvc.perform(post(path(other) + suffix).with(SessionTestSupport.authenticated(other.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isNotFound());
        mvc.perform(post(path(owner) + suffix).with(SessionTestSupport.authenticated(other.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isForbidden());
    }

    @Test
    void preflightChecksPrivateVariantWithoutWritingOrBilling() throws Exception {
        Actor owner = actor(null), other = actor(null);
        var created = mvc.perform(post(path(owner) + "/" + PLANNING).with(SessionTestSupport.authenticated(owner.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(payload("", "NEW"))).andReturn();
        var row = json.readTree(created.getResponse().getContentAsByteArray()).path("data");
        String suffix = "/" + row.get("code").asText() + "/format-check";
        String original = row.get("content").asText(), revision = row.get("revision").asText();
        String missing = original.substring(0, original.indexOf("## 7.")) + original.substring(original.indexOf("## 8."));
        String draft = json.writeValueAsString(Map.of("content", missing, "expectedRevision", revision));
        int calls = jdbc.queryForObject("select count(*) from ai_call_log", Integer.class);
        int ledger = jdbc.queryForObject("select count(*) from point_ledger", Integer.class);
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(post(path(owner) + suffix).with(SessionTestSupport.authenticated(owner.credential()))
                .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid", is(false))).andExpect(jsonPath("$.data.canOrganize", is(true)))
                .andExpect(jsonPath("$.data.issues[0].code", is("MISSING")));
        }
        mvc.perform(post(path(owner) + suffix).with(SessionTestSupport.authenticated(owner.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("content", original, "expectedRevision", revision, "templateRevision", "obsolete"))))
            .andExpect(status().isConflict());
        mvc.perform(post(path(other) + suffix).with(SessionTestSupport.authenticated(other.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isNotFound());
        mvc.perform(post(path(owner) + suffix).with(SessionTestSupport.authenticated(other.credential()))
            .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from ai_call_log", Integer.class)).isEqualTo(calls);
        assertThat(jdbc.queryForObject("select count(*) from point_ledger", Integer.class)).isEqualTo(ledger);
        mvc.perform(get(path(owner) + "/" + row.get("code").asText()).with(SessionTestSupport.authenticated(owner.credential())))
            .andExpect(jsonPath("$.data.content", is(original))).andExpect(jsonPath("$.data.revision", is(revision)));
    }

    private String path(Actor actor) { return "/api/tenants/" + actor.tenantId() + "/workflow-skills"; }

    private Actor actor(String fixedMobile) throws Exception {
        String mobile = fixedMobile == null ? Long.toString(MOBILE.incrementAndGet()) : fixedMobile;
        MvcResult registered = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("mobile", mobile, "verificationCode", registrationVerificationCode(mvc, mobile),
                    "nickname", "Skill User", "password", "Password123"))))
            .andExpect(status().isOk()).andReturn();
        String credential = SessionTestSupport.sessionCredential(registered);
        Long userId = jdbc.queryForObject("select id from app_user where mobile=?", Long.class, mobile);
        MvcResult created = mvc.perform(post("/api/tenants").with(SessionTestSupport.authenticated(credential))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("name", "团队" + userId, "type", "STUDIO"))))
            .andExpect(status().isOk()).andReturn();
        Number id = com.jayway.jsonpath.JsonPath.read(created.getResponse().getContentAsString(), "$.data.id");
        rbac.initializeTenant(id.longValue());
        return new Actor(credential, userId, id.longValue());
    }

    private record Actor(String credential, Long userId, Long tenantId) { }
}

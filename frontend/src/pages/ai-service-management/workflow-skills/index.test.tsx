import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { App } from 'antd';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
  access: {
    canEditWorkflowSkills: true,
    canViewWorkflowAgents: true,
    canManageTenantWorkflowSkills: true,
    canViewTenantWorkflowSkills: true,
  },
  currentTenantId: 7,
  queryTemplates: vi.fn(),
  queryTenantSkills: vi.fn(),
  queryTenantSkill: vi.fn(),
  queryTenantTemplate: vi.fn(),
  updateTenantSkill: vi.fn(),
  restoreTenantSkill: vi.fn(),
  queryAgents: vi.fn(),
  querySkills: vi.fn(),
  updateSkill: vi.fn(),
  querySkill: vi.fn(),
}));

vi.mock('@umijs/max', () => ({
  request: mocks.queryTemplates,
  useAccess: () => mocks.access,
  useModel: () => ({
    initialState: { currentTenantId: mocks.currentTenantId },
  }),
}));
vi.mock('../workflow-service', async () => {
  const actual = await vi.importActual<object>('../workflow-service');
  return {
    ...actual,
    queryWorkflowAgents: mocks.queryAgents,
    queryWorkflowSkills: mocks.querySkills,
    updateWorkflowSkill: mocks.updateSkill,
    queryWorkflowSkill: mocks.querySkill,
    queryTenantWorkflowSkills: mocks.queryTenantSkills,
    queryTenantWorkflowSkill: mocks.queryTenantSkill,
    queryTenantWorkflowSkillTemplate: mocks.queryTenantTemplate,
    updateTenantWorkflowSkill: mocks.updateTenantSkill,
    restoreTenantWorkflowSkill: mocks.restoreTenantSkill,
  };
});

import WorkflowSkillsPage, { TenantWorkflowSkillsPage } from './index';

const planning = {
  code: 'short-drama-storyboard-production',
  name: '短剧分镜制作',
  description: '分镜规则',
  content: '---\nname: 短剧分镜制作\ndescription: 分镜规则\n---\n本团队正文',
  revision: 'tenant-rev',
  scope: 'TENANT',
  tenantId: 7,
  tenantName: '甲团队',
  priority: 200,
  tenantEditable: true,
  referencingAgentCodes: ['short-drama-storyboard'],
};

const systemTemplate = {
  ...planning,
  scope: 'SYSTEM',
  tenantId: undefined,
  tenantName: undefined,
  priority: 100,
  revision: 'system-latest-revision',
  content: planning.content.replace(
    '本团队正文',
    '最新系统完整规则与素材占位方式',
  ),
};

describe('WorkflowSkillsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mocks.access.canEditWorkflowSkills = true;
    mocks.access.canViewWorkflowAgents = true;
    mocks.access.canManageTenantWorkflowSkills = true;
    mocks.access.canViewTenantWorkflowSkills = true;
    mocks.currentTenantId = 7;
    mocks.queryTemplates.mockImplementation(async (url: string) => url.endsWith('/format-check') ? {data:{valid:true,canOrganize:true,issues:[],scope:'分镜 V1',templateRevision:'system-v1'}} : { data: [{ code: planning.code, name: planning.name }] });
    mocks.queryTenantSkills.mockResolvedValue({
      data: [planning],
    });
    mocks.queryTenantSkill.mockResolvedValue({ data: planning });
    mocks.queryTenantTemplate.mockResolvedValue({ data: systemTemplate });
    mocks.updateTenantSkill.mockResolvedValue({ success: true });
    mocks.restoreTenantSkill.mockResolvedValue({ success: true });
    mocks.queryAgents.mockResolvedValue({
      success: true,
      data: [{ code: 'screenplay-agent', name: '编剧 Agent' }],
    });
    mocks.querySkills.mockResolvedValue({
      success: true,
      data: [
        {
          code: 'rewrite-guide',
          name: '改写指南',
          description: '规范',
          content: '---\nname: rewrite-guide\ndescription: 规范\n---\n正文',
          revision: 'hash-1',
          referencingAgentCodes: ['screenplay-agent'],
        },
      ],
    });
    mocks.updateSkill.mockResolvedValue({ success: true, data: {} });
    mocks.querySkill.mockResolvedValue({
      success: true,
      data: {
        code: 'rewrite-guide',
        name: '改写指南',
        description: '新规范',
        content:
          '---\nname: rewrite-guide\ndescription: 新规范\n---\n服务器正文',
        revision: 'hash-2',
        referencingAgentCodes: ['screenplay-agent'],
      },
    });
  });

  it('edits the complete SKILL.md and shows reference impact', async () => {
    render(
      <App>
        <WorkflowSkillsPage />
      </App>,
    );
    expect(await screen.findByText('改写指南')).toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: /新增系统 Skill/ }),
    ).toBeInTheDocument();
    expect(await screen.findByText('编剧 Agent')).toHaveAttribute(
      'title',
      'screenplay-agent',
    );
    fireEvent.click(screen.getByRole('button', { name: /编辑/ }));
    expect(await screen.findByDisplayValue('rewrite-guide')).toBeDisabled();
    expect(screen.getByDisplayValue(/name: rewrite-guide/)).toBeInTheDocument();
    expect(screen.getAllByText(/screenplay-agent/).length).toBeGreaterThan(0);
    expect(
      screen.getByText('当前引用：编剧 Agent（screenplay-agent）'),
    ).toBeInTheDocument();
    expect(screen.getAllByText(/保存后立即生效/).length).toBeGreaterThan(0);
  });

  it('is read-only without edit permission', async () => {
    mocks.access.canEditWorkflowSkills = false;
    render(
      <App>
        <WorkflowSkillsPage />
      </App>,
    );
    await waitFor(() => expect(mocks.querySkills).toHaveBeenCalled());
    expect(
      screen.queryByRole('button', { name: /新增系统 Skill/ }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: /编辑/ }),
    ).not.toBeInTheDocument();
  });

  it('maps built-in references without requesting unauthorized Agent data', async () => {
    mocks.access.canViewWorkflowAgents = false;
    mocks.querySkills.mockResolvedValueOnce({
      success: true,
      data: [
        {
          code: 'guide',
          name: '解析规范',
          description: '规范',
          referencingAgentCodes: ['short-drama-storyboard', 'unknown-agent'],
        },
      ],
    });
    render(
      <App>
        <WorkflowSkillsPage />
      </App>,
    );
    expect(await screen.findByText('分镜规划')).toHaveAttribute(
      'title',
      'short-drama-storyboard',
    );
    expect(screen.getByText('unknown-agent')).toBeInTheDocument();
    expect(mocks.queryAgents).not.toHaveBeenCalled();
  });

  it('keeps Skills available when Agent names fail to load', async () => {
    mocks.queryAgents.mockRejectedValueOnce(new Error('unavailable'));
    render(
      <App>
        <WorkflowSkillsPage />
      </App>,
    );
    expect(await screen.findByText('改写指南')).toBeInTheDocument();
    expect(screen.getByText('screenplay-agent')).toBeInTheDocument();
  });

  it('combines Agent and scope dropdown filters', async () => {
    render(
      <App>
        <WorkflowSkillsPage />
      </App>,
    );
    await screen.findByText('改写指南');
    fireEvent.mouseDown(screen.getByLabelText('按 Agent 筛选'));
    fireEvent.click(
      await screen.findByText('分镜规划（short-drama-storyboard）', {
        selector: '.ant-select-item-option-content',
      }),
    );
    await waitFor(() =>
      expect(mocks.querySkills).toHaveBeenLastCalledWith(
        undefined,
        expect.objectContaining({ agentCode: 'short-drama-storyboard' }),
      ),
    );
    fireEvent.mouseDown(screen.getByLabelText('按系统内置筛选'));
    fireEvent.click(
      await screen.findByText('租户级', {
        selector: '.ant-select-item-option-content',
      }),
    );
    await waitFor(() =>
      expect(mocks.querySkills).toHaveBeenLastCalledWith(
        undefined,
        expect.objectContaining({
          agentCode: 'short-drama-storyboard',
          scope: 'TENANT',
        }),
      ),
    );
  });

  it('saves an organized existing variant as a separate candidate using its base template', async () => {
    const original = { ...planning, code: 'variant-original', templateCode: planning.code };
    mocks.queryTenantSkill.mockResolvedValue({ data: original });
    const candidate = `${planning.content}\n候选内容`;
    mocks.queryTemplates.mockImplementation(async (url: string) => url.endsWith('/organize-preview') ? { data: { content: candidate, templateRevision: 'system-v1', placements: [], conflicts: [], addedSections: ['字段映射与正式保存'] } } : url.endsWith('/format-check') ? { data: { valid: true, issues: [], templateRevision: 'system-v1' } } : {data: []});
    render(<App><WorkflowSkillsPage tenantId={7} /></App>);
    fireEvent.click(await screen.findByRole('button', { name: /编辑/ }));
    fireEvent.click(await screen.findByRole('button', { name: '按系统模板整理' }));
    fireEvent.click(await screen.findByRole('button', { name: '另存为候选草稿' }));
    await waitFor(() => expect(screen.getByLabelText('完整 SKILL.md')).toHaveValue(candidate));
    expect(mocks.updateTenantSkill).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '保存团队方案' }));
    await waitFor(() => expect(mocks.updateTenantSkill.mock.calls).toEqual([[7, planning.code, candidate, 'NEW', 'system-v1']]));
  });

  it('edits only its own tenant Skill using its tenant revision', async () => {
    render(
      <App>
        <WorkflowSkillsPage tenantId={7} />
      </App>,
    );
    fireEvent.click(await screen.findByRole('button', { name: /编辑/ }));
    const editor = await screen.findByLabelText('完整 SKILL.md');
    fireEvent.change(editor, {
      target: { value: `${planning.content}\n团队规则` },
    });
    fireEvent.click(screen.getByRole('button', { name: '保存团队方案' }));
    await waitFor(() =>
      expect(mocks.updateTenantSkill).toHaveBeenCalledWith(
        7,
        planning.code,
        `${planning.content}\n团队规则`,
        'tenant-rev',
        'system-v1',
      ),
    );
    expect(mocks.updateSkill).not.toHaveBeenCalled();
    expect(
      screen.queryByRole('button', { name: /新增系统 Skill/ }),
    ).not.toBeInTheDocument();
    expect(screen.queryByText('基础规范')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('按系统内置筛选')).not.toBeInTheDocument();
    expect(mocks.querySkill).not.toHaveBeenCalled();
    expect(mocks.queryAgents).not.toHaveBeenCalled();
  });

  it('prefills the latest complete system template and saves an independent tenant copy', async () => {
    mocks.queryTenantSkills.mockResolvedValue({ data: [] });
    render(
      <App>
        <WorkflowSkillsPage tenantId={7} />
      </App>,
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '新增团队 Skill' }),
    );
    const editor = await screen.findByLabelText('完整 SKILL.md');
    expect(editor).toHaveValue(systemTemplate.content);
    expect(mocks.queryTenantTemplate).toHaveBeenCalledWith(7, planning.code);
    const draft = `${(editor as HTMLTextAreaElement).value}\n镜头表达偏好`;
    fireEvent.change(editor, { target: { value: draft } });
    fireEvent.click(screen.getByRole('button', { name: '保存团队方案' }));
    await waitFor(() =>
      expect(mocks.updateTenantSkill).toHaveBeenCalledWith(
        7,
        planning.code,
        draft,
        'NEW',
        'system-v1',
      ),
    );
    expect(mocks.queryTenantSkill).not.toHaveBeenCalled();
    expect(mocks.querySkill).not.toHaveBeenCalled();
    expect(mocks.querySkills).not.toHaveBeenCalled();
    await waitFor(() => expect(screen.queryByLabelText('新增团队 Skill 类型')).not.toBeInTheDocument());
  });

  it('keeps the editor closed on template failure and allows retry', async () => {
    mocks.queryTenantSkills.mockResolvedValue({ data: [] });
    mocks.queryTenantTemplate.mockRejectedValueOnce(
      new Error('系统模板加载失败'),
    );
    render(
      <App>
        <WorkflowSkillsPage tenantId={7} />
      </App>,
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '新增团队 Skill' }),
    );
    await screen.findByText('系统模板加载失败');
    expect(screen.queryByLabelText('完整 SKILL.md')).not.toBeInTheDocument();
    expect(mocks.updateTenantSkill).not.toHaveBeenCalled();
    await waitFor(() => expect(screen.getByRole('button', { name: '新增团队 Skill' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '新增团队 Skill' }));
    expect(await screen.findByLabelText('完整 SKILL.md')).toHaveValue(
      systemTemplate.content,
    );
  });

  it('ignores a pending template response after changing teams', async () => {
    mocks.queryTenantSkills.mockResolvedValue({ data: [] });
    let resolveTemplate: (value: unknown) => void = () => {};
    mocks.queryTenantTemplate.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveTemplate = resolve;
      }),
    );
    const page = render(
      <App>
        <TenantWorkflowSkillsPage />
      </App>,
    );
    const create = await screen.findByRole('button', {
      name: '新增团队 Skill',
    });
    fireEvent.click(create);
    fireEvent.click(create);
    expect(mocks.queryTenantTemplate).toHaveBeenCalledTimes(1);
    mocks.currentTenantId = 8;
    page.rerender(
      <App>
        <TenantWorkflowSkillsPage />
      </App>,
    );
    resolveTemplate({ data: systemTemplate });
    await waitFor(() =>
      expect(mocks.queryTenantSkills).toHaveBeenCalledWith(
        8,
        undefined,
        expect.anything(),
      ),
    );
    expect(screen.queryByLabelText('完整 SKILL.md')).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: '新增团队 Skill' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '新增团队 Skill' }));
    expect(await screen.findByLabelText('完整 SKILL.md')).toHaveValue(
      systemTemplate.content,
    );
    fireEvent.click(screen.getByRole('button', { name: '保存团队方案' }));
    await waitFor(() =>
      expect(mocks.updateTenantSkill).toHaveBeenCalledWith(
        8,
        planning.code,
        systemTemplate.content,
        'NEW',
        'system-v1',
      ),
    );
  });

  it('shows maintenance controls after the server authorizes the team list even with stale client access', async () => {
    mocks.access.canManageTenantWorkflowSkills = false;
    render(
      <App>
        <WorkflowSkillsPage tenantId={7} />
      </App>,
    );
    expect(await screen.findByText('甲团队（7）')).toBeInTheDocument();
    expect(screen.getByText('200')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /编辑/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /删除/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增团队 Skill' })).toBeInTheDocument();
  });

  it('restores only the selected tenant override', async () => {
    mocks.queryTenantSkills.mockResolvedValue({
      data: [
        {
          ...planning,
          scope: 'TENANT',
          tenantId: 7,
          tenantName: '甲团队',
          revision: 'tenant-rev',
        },
      ],
    });
    render(
      <App>
        <WorkflowSkillsPage tenantId={7} />
      </App>,
    );
    expect(await screen.findByText('甲团队（7）')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '删除' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认删除' }));
    await waitFor(() =>
      expect(mocks.restoreTenantSkill).toHaveBeenCalledWith(
        7,
        planning.code,
        'tenant-rev',
      ),
    );
  });

  it('does not carry stale responses or draft state across team changes', async () => {
    let resolveFirst: (value: unknown) => void = () => {};
    mocks.queryTenantSkills.mockImplementation((tenantId) =>
      tenantId === 7
        ? new Promise((resolve) => {
            resolveFirst = resolve;
          })
        : Promise.resolve({ data: [{ ...planning, name: '乙团队规则' }] }),
    );
    const page = render(
      <App>
        <TenantWorkflowSkillsPage />
      </App>,
    );
    await waitFor(() =>
      expect(mocks.queryTenantSkills).toHaveBeenCalledWith(
        7,
        undefined,
        expect.anything(),
      ),
    );
    mocks.currentTenantId = 8;
    page.rerender(
      <App>
        <TenantWorkflowSkillsPage />
      </App>,
    );
    await screen.findByText('乙团队规则');
    resolveFirst({ data: [{ ...planning, name: '甲团队旧响应' }] });
    await waitFor(() =>
      expect(screen.queryByText('甲团队旧响应')).not.toBeInTheDocument(),
    );
    expect(screen.getByText('乙团队规则')).toBeInTheDocument();
  });

  it('preserves unsaved content on revision conflict and reloads only on demand', async () => {
    mocks.updateSkill.mockRejectedValue({
      data: { errorMessage: 'Skill 已被其他人修改，发生冲突' },
    });
    render(
      <App>
        <WorkflowSkillsPage />
      </App>,
    );
    await screen.findByText('改写指南');
    fireEvent.click(screen.getByRole('button', { name: /编辑/ }));
    const editor = await screen.findByLabelText('完整 SKILL.md');
    const draft =
      '---\nname: rewrite-guide\ndescription: 我的修改\n---\n未保存正文';
    fireEvent.change(editor, { target: { value: draft } });
    fireEvent.click(screen.getByRole('button', { name: '保存并立即生效' }));

    expect(await screen.findByText(/发生冲突/)).toBeInTheDocument();
    expect(editor).toHaveValue(draft);
    expect(mocks.querySkill).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: /加载最新文件/ }));
    await waitFor(() =>
      expect(mocks.querySkill).toHaveBeenCalledWith('rewrite-guide'),
    );
    expect(
      (screen.getByLabelText('完整 SKILL.md') as HTMLTextAreaElement).value,
    ).toContain('服务器正文');
  });
});

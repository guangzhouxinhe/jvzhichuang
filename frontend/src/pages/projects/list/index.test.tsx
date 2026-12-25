import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import ProjectList from './index';

const mocks = vi.hoisted(() => ({
  historyPush: vi.fn(),
  canCreateProject: true,
  deleteProject: vi.fn(),
  confirm: vi.fn(),
  messageError: vi.fn(),
  messageSuccess: vi.fn(),
  queryProjects: vi.fn(),
  queryTenantMembers: vi.fn(),
}));

vi.mock('@umijs/max', () => ({
  history: {
    push: mocks.historyPush,
  },
  request: async () => ({ data: [] }),
  useAccess: () => ({ canCreateProject: mocks.canCreateProject }),
}));

vi.mock('@/services/account-team/auth', () => ({
  getCurrentTenantId: () => 9,
}));

vi.mock('@/components/ProjectArtStylePicker', () => ({
  default: () => <div data-testid="project-art-style-picker" />,
}));

vi.mock('./service', () => ({
  createProject: vi.fn(),
  deleteProject: mocks.deleteProject,
  queryProjects: async (...args: unknown[]) => {
    const response = await mocks.queryProjects(...args);
    return { ...response, data: Array.isArray(response.data)
      ? { data: response.data, total: response.data.length, current: 1, pageSize: 20 } : response.data };
  },
  queryTenantMembers: mocks.queryTenantMembers,
  updateProject: vi.fn(),
  updateProjectStatus: vi.fn(),
}));

vi.mock('@ant-design/icons', () => ({
  DeleteOutlined: () => <span data-testid="delete-icon" />,
  EditOutlined: () => <span data-testid="edit-icon" />,
  MoreOutlined: () => <span data-testid="more-icon" />,
  PlusOutlined: () => <span data-testid="plus-icon" />,
  TeamOutlined: () => <span data-testid="team-icon" />,
  ThunderboltOutlined: () => <span data-testid="points-icon" />,
}));

vi.mock('antd', () => ({
  Spin: () => <span aria-hidden="true" />,
  App: {
    useApp: () => ({ modal: { confirm: mocks.confirm }, message: { error: mocks.messageError, success: mocks.messageSuccess } }),
  },
  Button: ({ children, icon, onClick, type, disabled }: any) => (
    <button
      type="button"
      data-button-type={type}
      disabled={disabled}
      onClick={onClick}
    >
      {icon}
      {children}
    </button>
  ),
  Empty: ({ description, children }: any) => <div>{description}{children}</div>,
  Pagination: ({ current, onChange }: any) => <button type="button" aria-label="下一页" onClick={() => onChange(current + 1, 20)}>下一页</button>,
  Select: ({ value, options, onChange, 'aria-label': label }: any) => (
    <><select multiple aria-label={label} value={value}
      onChange={(event) => onChange(Array.from(event.target.selectedOptions, option => option.value))}>
      {options.map((option: any) => <option key={option.value} value={option.value}>{option.label}</option>)}
    </select><button type="button" aria-label="清空项目状态" onClick={() => onChange([])}>清空</button></>
  ),
  Space: ({ children }: any) => <div>{children}</div>,
  Tag: ({ children }: any) => <span>{children}</span>,
}));

vi.mock('@ant-design/pro-components', () => ({
  ModalForm: ({ children, title, trigger, onOpenChange }: any) => {
    const [open, setOpen] = require('react').useState(false);
    return <div>{require('react').cloneElement(trigger, {
      onClick: () => { trigger.props.onClick?.(); setOpen(true); onOpenChange?.(true); },
    })}{open && <form aria-label={title}>{children}</form>}</div>;
  },
  PageContainer: ({ children }: any) => <main>{children}</main>,
  ProFormDatePicker: ({ label }: any) => <span>{label}</span>,
  ProFormSelect: ({ label }: any) => <span>{label}</span>,
  ProFormText: ({ label }: any) => <span>{label}</span>,
  ProFormTextArea: ({ label }: any) => <span>{label}</span>,
  ProTable: ({ columns = [], request, toolBarRender }: any) => {
    const [rows, setRows] = require('react').useState([]);
    require('react').useEffect(() => {
      request?.().then((response: any) => setRows(response.data || []));
    }, [request]);

    return (
      <section>
        <div>{toolBarRender?.()}</div>
        {rows.map((record: any) => (
          <div key={record.id}>
            <span>{record.name}</span>
            {columns
              .find((column: any) => column.valueType === 'option')
              ?.render?.(null, record)}
          </div>
        ))}
      </section>
    );
  },
}));

describe('ProjectList', () => {
  afterEach(() => vi.unstubAllGlobals());
  beforeEach(() => {
    vi.stubGlobal('IntersectionObserver', class {
      constructor(private callback: IntersectionObserverCallback) {}
      observe() { this.callback([{ isIntersecting: true }] as IntersectionObserverEntry[], this as unknown as IntersectionObserver); }
      disconnect() {}
    });
    vi.clearAllMocks();
    mocks.canCreateProject = true;
    mocks.queryTenantMembers.mockResolvedValue({ data: [] });
    mocks.queryProjects.mockResolvedValue({
      success: true,
      data: [
        {
          id: 1,
          name: '测试短剧',
          code: 'TEST_DRAMA',
          status: 'IN_PROGRESS',
          memberCount: 3,
          capabilities: {
            canView: true,
            canEdit: true,
            canDelete: false,
            canManageMembers: false,
            canManageRoles: false,
          },
        },
      ],
    });
  });

  it('opens the production workbench script page by clicking the project card', async () => {
    render(<ProjectList />);

    await screen.findByText('测试短剧');
    fireEvent.click(screen.getByRole('button', { name: '进入测试短剧' }));

    expect(mocks.historyPush).toHaveBeenCalledWith(
      '/projects/1/production-workbench/script',
    );
  });

  it('loads tenant members only when opening the project editor', async () => {
    render(<ProjectList />);

    await screen.findByText('测试短剧');
    expect(mocks.queryTenantMembers).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '编辑' }));
    await waitFor(() => {
      expect(mocks.queryTenantMembers).toHaveBeenCalledWith(9);
    });
  });

  it('renders project cards with cover, status, owner and creation metadata', async () => {
    mocks.queryProjects.mockResolvedValue({
      success: true,
      data: [
        {
          id: 3,
          name: '卡片项目',
          code: 'CARD_PROJECT',
          coverUrl: 'https://example.com/card.jpg',
          coverStatus: 'READY',
          ownerName: '张编剧',
          status: 'COMPLETED',
          memberCount: 4,
          consumedPoints: 652844,
          createdAt: '2026-08-25T12:29:45Z',
          capabilities: {
            canView: true,
            canEdit: false,
            canDelete: false,
            canManageMembers: false,
            canManageRoles: false,
          },
        },
      ],
    });

    render(<ProjectList />);

    expect(await screen.findByText('卡片项目')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('img', { name: '卡片项目封面' })).toHaveAttribute(
      'src', 'https://example.com/card.jpg',
    ));
    expect(screen.getByLabelText('卡片项目封面加载中')).toHaveTextContent('加载中');
    fireEvent.load(screen.getByRole('img', { name: '卡片项目封面' }));
    await waitFor(() => expect(screen.queryByLabelText('卡片项目封面加载中')).not.toBeInTheDocument());
    expect(screen.getByText('已完成')).toBeInTheDocument();
    expect(screen.getByText('张编剧')).toBeInTheDocument();
    expect(screen.getByText(/2026-08-25/)).toBeInTheDocument();
    expect(screen.getByLabelText('4 位成员')).toBeInTheDocument();
    expect(screen.getByLabelText('已消耗 652,844 积分')).toBeInTheDocument();
    expect(screen.queryByText('短剧项目')).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: '进入' }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: '进度' }),
    ).not.toBeInTheDocument();
  });

  it('opens the independent short drama creation page from toolbar', async () => {
    render(<ProjectList />);

    await screen.findByText('测试短剧');
    fireEvent.click(screen.getByRole('button', { name: /创建项目/ }));

    expect(mocks.historyPush).toHaveBeenCalledWith('/short-drama-creation');
  });

  it('hides edit controls when the project capability denies editing', async () => {
    mocks.queryProjects.mockResolvedValue({
      success: true,
      data: [
        {
          id: 2,
          name: '只读项目',
          code: 'READ_ONLY',
          status: 'IN_PROGRESS',
          memberCount: 1,
          capabilities: {
            canView: true,
            canEdit: false,
            canDelete: false,
            canManageMembers: false,
            canManageRoles: false,
          },
        },
      ],
    });

    render(<ProjectList />);

    await screen.findByText('只读项目');
    expect(
      screen.queryByRole('button', { name: /编辑/ }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: /归档/ }),
    ).not.toBeInTheDocument();
  });

  it('offers a first-project action when the selected team has no projects', async () => {
    mocks.queryProjects.mockResolvedValue({ success: true, data: [] });
    render(<ProjectList />);
    await screen.findByText('暂无符合所选状态的项目');
    fireEvent.click(screen.getByRole('button', { name: '清空项目状态' }));
    const button = await screen.findByRole('button', { name: '创建第一个项目' });
    expect(screen.getByText('创建你的第一个短剧项目')).toBeInTheDocument();
    fireEvent.click(button);
    expect(mocks.historyPush).toHaveBeenCalledWith('/short-drama-creation');
  });

  it('does not offer first-project creation to users without create permission', async () => {
    mocks.canCreateProject = false;
    mocks.queryProjects.mockResolvedValue({ success: true, data: [] });
    render(<ProjectList />);
    await screen.findByText('暂无符合所选状态的项目');
    expect(screen.queryByRole('button', { name: '创建第一个项目' })).not.toBeInTheDocument();
  });

  it('hides project creation without tenant PROJECT:CREATE permission', async () => {
    mocks.canCreateProject = false;
    render(<ProjectList />);
    await screen.findByText('测试短剧');
    expect(
      screen.queryByRole('button', { name: /创建项目/ }),
    ).not.toBeInTheDocument();
  });

  it('defaults to pending and active projects with exactly three status options', async () => {
    render(<ProjectList />);
    await screen.findByText('测试短剧');
    const selector = screen.getByRole('listbox', { name: '项目状态' }) as HTMLSelectElement;
    expect(Array.from(selector.options, option => option.text)).toEqual(['未开始', '进行中', '已归档']);
    expect(Array.from(selector.selectedOptions, option => option.value)).toEqual(['NOT_STARTED', 'IN_PROGRESS']);
    expect(mocks.queryProjects).toHaveBeenCalledWith(
      { current: 1, pageSize: 20, statuses: 'NOT_STARTED,IN_PROGRESS' }, expect.anything(),
    );
  });

  it('resets to page one when changing status and clears the server filter when deselected', async () => {
    render(<ProjectList />);
    await screen.findByText('测试短剧');
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));
    await waitFor(() => expect(mocks.queryProjects).toHaveBeenLastCalledWith(
      { current: 2, pageSize: 20, statuses: 'NOT_STARTED,IN_PROGRESS' }, expect.anything(),
    ));
    const selector = screen.getByRole('listbox', { name: '项目状态' }) as HTMLSelectElement;
    Array.from(selector.options).forEach(option => { option.selected = option.value === 'ARCHIVED'; });
    fireEvent.change(selector);
    await waitFor(() => expect(mocks.queryProjects).toHaveBeenLastCalledWith(
      { current: 1, pageSize: 20, statuses: 'ARCHIVED' }, expect.anything(),
    ));
    fireEvent.click(screen.getByRole('button', { name: '清空项目状态' }));
    await waitFor(() => expect(mocks.queryProjects).toHaveBeenLastCalledWith(
      { current: 1, pageSize: 20, statuses: undefined }, expect.anything(),
    ));
  });

  it('shows a filter empty state without claiming that the team has never created projects', async () => {
    mocks.queryProjects.mockResolvedValue({ success: true, data: [] });
    render(<ProjectList />);
    await screen.findByText('暂无符合所选状态的项目');
    expect(screen.queryByRole('button', { name: '创建第一个项目' })).not.toBeInTheDocument();
  });

  it('requests the next server page and displays its authorized total', async () => {
    mocks.queryProjects.mockResolvedValue({ success: true,
      data: { data: [], current: 1, pageSize: 20, total: 45 } });
    render(<ProjectList />);
    await screen.findByText('共 45 个项目');
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));
    await waitFor(() => expect(mocks.queryProjects).toHaveBeenCalledWith({ current: 2, pageSize: 20, statuses: 'NOT_STARTED,IN_PROGRESS' }, expect.anything()));
  });
  it('keeps only edit and status actions without showing the internal project code', async () => {
    const response = await mocks.queryProjects();
    response.data[0].code = 'SHORT_DRAMA_1790949676308';
    response.data[0].status = 'NOT_STARTED';
    mocks.queryProjects.mockResolvedValue(response);
    render(<ProjectList />);
    await screen.findByText('测试短剧');
    const menu = screen.getByLabelText('测试短剧更多操作').closest('details');
    expect(menu).not.toBeNull();
    expect(within(menu as HTMLElement).getAllByRole('button')).toHaveLength(2);
    expect(
      within(menu as HTMLElement).getByRole('button', { name: '编辑' }),
    ).toBeInTheDocument();
    expect(
      within(menu as HTMLElement).getByRole('button', { name: '启动' }),
    ).toBeInTheDocument();
    expect(
      screen.queryByText('SHORT_DRAMA_1790949676308'),
    ).not.toBeInTheDocument();
    expect(
      within(menu as HTMLElement).queryByRole('button', { name: '删除' }),
    ).not.toBeInTheDocument();
  });

  it('deletes an archived project only after confirmation and refreshes the list', async () => {
    const response = await mocks.queryProjects();
    response.data[0].status = 'ARCHIVED';
    response.data[0].capabilities.canDelete = true;
    mocks.queryProjects.mockResolvedValue(response);

    render(<ProjectList />);

    await screen.findByText('测试短剧');
    const menu = screen.getByLabelText('测试短剧更多操作').closest('details') as HTMLElement;
    expect(
      within(menu).getByRole('button', { name: '编辑' }),
    ).toBeInTheDocument();
    expect(
      within(menu).getByRole('button', { name: '删除' }),
    ).toBeInTheDocument();
    expect(
      within(menu).queryByRole('button', { name: '归档' }),
    ).not.toBeInTheDocument();
    const callsBeforeDelete = mocks.queryProjects.mock.calls.length;

    mocks.confirm.mockReturnValueOnce({ update: vi.fn() });
    fireEvent.click(within(menu).getByRole('button', { name: '删除' }));
    expect(mocks.deleteProject).not.toHaveBeenCalled();
    const dialog = mocks.confirm.mock.calls[0][0];
    expect(dialog.content).toMatch(/删除后，项目将从列表中移除。.*清理后无法恢复。/);
    await dialog.onOk();

    await waitFor(() => expect(mocks.deleteProject).toHaveBeenCalledExactlyOnceWith(1));
    expect(mocks.messageSuccess).toHaveBeenCalledWith('项目已删除');
    await waitFor(() => expect(mocks.queryProjects.mock.calls.length).toBeGreaterThan(callsBeforeDelete));
  });

  it('does not show an empty operation menu for read-only projects', async () => {
    const response = await mocks.queryProjects();
    response.data[0].capabilities.canEdit = false;
    mocks.queryProjects.mockResolvedValue(response);
    render(<ProjectList />);
    await screen.findByText('测试短剧');
    expect(screen.queryByLabelText('测试短剧更多操作')).not.toBeInTheDocument();
  });
});

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import ProductionWorkbench from './index';

const mocks = vi.hoisted(() => ({
  app: { message: { error: vi.fn(), success: vi.fn() } },
  historyPush: vi.fn(),
  queryProjectMetadata: vi.fn(),
  queryProject: vi.fn(),
  updateProject: vi.fn(),
  queryTeamPointAccount: vi.fn(),
  queryScriptContent: vi.fn(),
  queryProjectAiConfig: vi.fn(),
  queryProjectAiModels: vi.fn(),
  saveProjectAiConfig: vi.fn(),
}));

vi.mock('@umijs/max', () => ({
  history: {
    push: mocks.historyPush,
  },
  useLocation: () => ({
    pathname: '/projects/1/production-workbench/settings',
  }),
  useParams: () => ({ id: '1' }),
  Outlet: () => <div data-testid="outlet" />,
}));

vi.mock('@/services/account-team/project', () => ({
  hasProjectPermission: () => true,
  queryProjectMetadata: mocks.queryProjectMetadata,
  queryProject: mocks.queryProject,
  updateProject: mocks.updateProject,
  canUseProjectFeatures: () => true,
}));

vi.mock('./ai-config/service', () => ({
  queryProjectAiConfig: mocks.queryProjectAiConfig,
  queryProjectAiModels: mocks.queryProjectAiModels,
  saveProjectAiConfig: mocks.saveProjectAiConfig,
}));

vi.mock('./service', () => ({
  queryScriptContent: mocks.queryScriptContent,
}));

vi.mock('@/services/account-team/auth', () => ({
  getCurrentTenantId: () => 10,
}));

vi.mock('@/services/account-team/points', () => ({
  queryTeamPointAccount: mocks.queryTeamPointAccount,
}));

vi.mock('antd', () => ({
  App: {
    useApp: () => mocks.app,
  },
  Button: ({ children, icon, onClick, ...props }: any) => (
    <button type="button" onClick={onClick} {...props}>
      {icon}
      {children}
    </button>
  ),
  Flex: ({ children }: any) => <div>{children}</div>,
  Input: ({ value, onChange, onPressEnter: _onPressEnter, ...props }: any) => (
    <input value={value} onChange={onChange} {...props} />
  ),
  Modal: ({ title, open, children, onOk, onCancel, footer, okText = '确定' }: any) =>
    open ? (
      <section role="dialog" aria-label={title}>
        {children}
        {onOk ? <button type="button" onClick={onOk}>{okText}</button> : null}
        {onCancel && footer !== null ? <button type="button" onClick={onCancel}>取消</button> : null}
      </section>
    ) : null,
  Empty: ({ description }: any) => <div>{description}</div>,
  Spin: ({ children }: any) => <div>{children}</div>,
  Select: ({ id, options, value, onChange, disabled, placeholder, 'aria-label': label }: any) => (
    <select id={id} aria-label={label} value={value ?? ''} disabled={disabled} onChange={(event) => onChange(Number(event.target.value))}>
      <option value="">{placeholder}</option>
      {options.map((option: any) => <option key={option.value} value={option.value}>{option.label}</option>)}
    </select>
  ),
  Tag: ({ children }: any) => <span>{children}</span>,
  Result: ({ status, title }: any) => <div>{status} {title}</div>,
  Typography: {
    Text: ({ children }: any) => <span>{children}</span>,
    Title: ({ children }: any) => <h2>{children}</h2>,
    Paragraph: ({ children }: any) => <p>{children}</p>,
  },
}));

vi.mock('@ant-design/icons', () => ({
  AudioOutlined: () => <span>audio</span>,
  ArrowLeftOutlined: () => <span>back</span>,
  ArrowRightOutlined: () => <span>next</span>,
  BookOutlined: () => <span>book</span>,
  CheckCircleFilled: () => <span>checked</span>,
  DownloadOutlined: () => <span>download</span>,
  EditOutlined: () => <span>edit</span>,
  PictureOutlined: () => <span>picture</span>,
  RobotOutlined: () => <span>robot</span>,
  SettingOutlined: () => <span>setting</span>,
  SoundOutlined: () => <span>sound</span>,
  SplitCellsOutlined: () => <span>split</span>,
  VideoCameraOutlined: () => <span>video</span>,
}));

describe('ProductionWorkbench shell', () => {
  it('shows download feedback and opens the download center without the global sidebar', async () => {
    render(<ProductionWorkbench />);
    await screen.findByTestId('outlet');
    fireEvent(window, new CustomEvent('download-center-created'));
    expect(mocks.app.message.success).toHaveBeenCalledWith(
      expect.objectContaining({ content: expect.anything() }),
    );
    fireEvent.click(screen.getByRole('button', { name: '下载中心' }));
    expect(mocks.historyPush).toHaveBeenCalledWith('/downloads');
  });
  it('ignores an older balance response and removes refresh listeners on unmount', async () => {
    let resolveOld!: (value: { data: { balance: number } }) => void;
    mocks.queryTeamPointAccount.mockReturnValueOnce(new Promise((resolve) => { resolveOld = resolve; }));
    const view = render(<ProductionWorkbench />);
    mocks.queryTeamPointAccount.mockResolvedValue({ data: { balance: 50 } });
    fireEvent(window, new Event('point-estimate-invalidated'));
    await screen.findByRole('button', { name: '团队积分 50，前往充值中心' });
    resolveOld({ data: { balance: 88 } });
    await waitFor(() => expect(screen.getByRole('button', { name: '团队积分 50，前往充值中心' })).toBeInTheDocument());
    view.unmount();
    mocks.queryTeamPointAccount.mockClear();
    fireEvent(window, new Event('focus'));
    fireEvent(window, new Event('point-estimate-invalidated'));
    expect(mocks.queryTeamPointAccount).not.toHaveBeenCalled();
  });
  it.each(['point-estimate-invalidated', 'focus'])('refreshes the header balance on %s', async (event) => {
    render(<ProductionWorkbench />);
    await screen.findByRole('button', { name: '团队积分 88，前往充值中心' });
    mocks.queryTeamPointAccount.mockResolvedValue({ data: { balance: 50 } });
    fireEvent(window, new Event(event));
    await screen.findByRole('button', { name: '团队积分 50，前往充值中心' });
  });
  it('loads metadata for the shell without fetching the project script body', async () => {
    render(<ProductionWorkbench />);
    await screen.findByTestId('outlet');
    expect(mocks.queryProjectMetadata).toHaveBeenCalledWith(1);
    expect(mocks.queryProject).not.toHaveBeenCalled();
  });

  beforeEach(() => {
    vi.clearAllMocks();
    mocks.queryProject.mockResolvedValue({ data: {} });
    mocks.queryProjectAiConfig.mockResolvedValue({ data: { projectId: 1, textModelId: 12 } });
    mocks.queryProjectAiModels.mockResolvedValue({ data: {
      textModels: [{ id: 12, name: 'GPT-6 Astra' }, { id: 18, name: 'GPT-6.1 Sol' }],
      imageModels: [], videoModels: [], audioModels: [],
    } });
    mocks.queryProjectMetadata.mockResolvedValue({
      data: {
        id: 1,
        name: '最危险的捉迷藏',
        aspectRatio: '9:16',
        videoResolution: '1080p',
        videoGenerateAudio: false,
        videoWatermark: true,
        fileFormat: 'SCRIPT',
        scriptType: 'PREMIUM_DRAMA',
        breakdownStrength: 'MEDIUM',
        visualStyle: '写实都市',
        effectivePermissions: ['MENU:PROJECTS'],
        capabilities: { canView: true, canEdit: true },
      },
    });
    mocks.queryTeamPointAccount.mockResolvedValue({
      data: { balance: 88 },
    });
    mocks.queryScriptContent.mockResolvedValue({
      data: {
        id: 2,
        projectId: 1,
        title: '第一稿',
        sourceType: 'TEXT',
        content: '这是完整原文。\n第二段也需要展示。',
        status: 'READY',
      },
    });
    mocks.updateProject.mockResolvedValue({
      data: {
        id: 1,
        name: '新项目名',
        aspectRatio: '9:16',
        visualStyle: '写实都市',
        effectivePermissions: ['MENU:PROJECTS'],
        capabilities: { canView: true, canEdit: true },
      },
    });
  });

  it('renders the shared header and navigates to child routes', async () => {
    render(<ProductionWorkbench />);

    expect(await screen.findByText('最危险的捉迷藏')).toBeInTheDocument();
    expect(screen.getByTestId('outlet')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /进入下一步/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '设定' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'AI 模型' })).toBeInTheDocument();
    expect(await screen.findByText((_, element) => element?.textContent === '✦ 88')).toBeInTheDocument();
    expect(screen.getAllByText('9:16').length).toBeGreaterThan(0);
    expect(screen.getByText('写实都市')).toBeInTheDocument();
    expect(screen.getByText('1080p')).toBeInTheDocument();
    expect(screen.queryByText('绘梦工坊')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '初始设定' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '角色资产' })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '返回' }));
    expect(mocks.historyPush).toHaveBeenCalledWith('/projects/list');

    fireEvent.click(screen.getByRole('button', { name: '分镜' }));

    expect(mocks.historyPush).toHaveBeenCalledWith(
      '/projects/1/production-workbench/storyboard',
    );

    fireEvent.click(screen.getByRole('button', { name: 'AI 模型' }));

    expect(screen.getByRole('dialog', { name: '项目 AI 模型' })).toBeInTheDocument();
  });

  it('discards unsaved model choices when cancelling and reopening the dialog', async () => {
    render(<ProductionWorkbench />);
    await screen.findByText('最危险的捉迷藏');
    fireEvent.click(screen.getByRole('button', { name: 'AI 模型' }));
    const dialog = screen.getByRole('dialog', { name: '项目 AI 模型' });
    const textModel = within(dialog).getByRole('combobox', { name: '文本模型' });
    await waitFor(() => expect(textModel).toHaveValue('12'));
    fireEvent.change(textModel, { target: { value: '18' } });
    fireEvent.click(within(dialog).getByRole('button', { name: '取消' }));
    expect(screen.queryByRole('dialog', { name: '项目 AI 模型' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'AI 模型' }));
    await waitFor(() => expect(screen.getByRole('combobox', { name: '文本模型' })).toHaveValue('12'));
    expect(mocks.saveProjectAiConfig).not.toHaveBeenCalled();
  });

  it('shows the full original script in a dialog', async () => {
    render(<ProductionWorkbench />);

    await screen.findByText('最危险的捉迷藏');
    fireEvent.click(screen.getByRole('button', { name: /查看原文/ }));

    expect(await screen.findByRole('dialog', { name: '剧本原文' })).toHaveTextContent(
      /这是完整原文。\s*第二段也需要展示。/,
    );
  });

  it('prefills and saves a renamed project in a dialog', async () => {
    render(<ProductionWorkbench />);

    await screen.findByText('最危险的捉迷藏');
    fireEvent.click(screen.getByRole('button', { name: '编辑项目名' }));
    const dialog = screen.getByRole('dialog', { name: '编辑项目名称' });
    const input = screen.getByRole('textbox', { name: '项目名称' });

    expect(input).toHaveValue('最危险的捉迷藏');
    fireEvent.change(input, { target: { value: ' 新项目名 ' } });
    fireEvent.click(screen.getByRole('button', { name: '保存' }));

    await waitFor(() => expect(mocks.updateProject).toHaveBeenCalledWith(
      1,
      expect.objectContaining({
        name: '新项目名',
        videoResolution: '1080p',
        videoGenerateAudio: false,
        videoWatermark: true,
      }),
    ));
    expect(dialog).not.toBeInTheDocument();
  });

  it.each([88, 0])('navigates to recharge when the header point balance is %i', async (balance) => {
    mocks.queryTeamPointAccount.mockResolvedValue({ data: { balance } });
    render(<ProductionWorkbench />);

    const points = await screen.findByRole('button', {
      name: `团队积分 ${balance}，前往充值中心`,
    });
    expect(points).toHaveTextContent(`✦ ${balance}`);
    fireEvent.click(points);

    expect(mocks.historyPush).toHaveBeenCalledWith('/recharge');
  });

  it('keeps the recharge entry available while the point balance is loading', async () => {
    mocks.queryTeamPointAccount.mockImplementation(() => new Promise(() => {}));
    render(<ProductionWorkbench />);
    await screen.findByText('最危险的捉迷藏');

    fireEvent.click(screen.getByRole('button', {
      name: '团队积分 -，前往充值中心',
    }));

    expect(mocks.historyPush).toHaveBeenCalledWith('/recharge');
  });

  it('navigates from settings to storyboard with the next-step action', async () => {
    render(<ProductionWorkbench />);

    fireEvent.click(screen.getByRole('button', { name: /进入下一步/ }));

    expect(mocks.historyPush).toHaveBeenCalledWith(
      '/projects/1/production-workbench/storyboard',
    );
  });

  it('renders the backend authorization failure for a forbidden dynamic route', async () => {
    mocks.queryProjectMetadata.mockRejectedValue({ response: { status: 403 } });

    render(<ProductionWorkbench />);

    expect(await screen.findByText(/无权访问该项目/)).toBeInTheDocument();
    expect(screen.queryByTestId('outlet')).not.toBeInTheDocument();
  });
});

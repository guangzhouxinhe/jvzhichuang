import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import TeamMembers from './index';

vi.mock('@/services/registration-capability', () => ({ useRegistrationCapability: () => 'disabled' }));

const mocks = vi.hoisted(() => ({
  createInvitation: vi.fn(),
  getCurrentTenantId: vi.fn(),
  memberType: 'OWNER',
  queryTenantMembers: vi.fn(),
  removeTenantMember: vi.fn(),
  success: vi.fn(),
}));

vi.mock('@ant-design/icons', () => ({
  PlusOutlined: () => <span data-testid="plus-icon" />,
}));

vi.mock('antd', () => ({
  App: {
    useApp: () => ({ message: { success: mocks.success } }),
  },
  Button: ({ children, icon, ...props }: any) => (
    <button type="button" {...props}>
      {icon}
      {children}
    </button>
  ),
  Empty: ({ description }: any) => <div>{description}</div>,
  Popconfirm: ({ children }: any) => <div>{children}</div>,
  Space: ({ children }: any) => <div>{children}</div>,
  Tag: ({ children }: any) => <span>{children}</span>,
}));

vi.mock('@ant-design/pro-components', () => ({
  ModalForm: ({ children, trigger }: any) => (
    <div>
      {trigger}
      {children}
    </div>
  ),
  PageContainer: ({ children }: any) => <main>{children}</main>,
  ProFormText: ({ label }: any) => <span>{label}</span>,
  ProTable: ({ headerTitle, request, toolBarRender }: any) => {
    request?.({}, {}, {});
    return (
      <section>
        <h1>{headerTitle}</h1>
        <div>{toolBarRender?.()}</div>
      </section>
    );
  },
}));

vi.mock('@/services/account-team/auth', () => ({
  getCurrentTenantId: mocks.getCurrentTenantId,
}));

vi.mock('@umijs/max', () => ({
  useModel: () => ({
    initialState: {
      tenantPermissions: mocks.memberType === 'OWNER' ? ['MENU:TEAM_MANAGEMENT'] : [],
      selectedTenant: { membership: { memberType: mocks.memberType } },
    },
  }),
}));

vi.mock('./service', () => ({
  createInvitation: mocks.createInvitation,
  queryTenantMembers: mocks.queryTenantMembers,
  removeTenantMember: mocks.removeTenantMember,
}));

describe('TeamMembers', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mocks.getCurrentTenantId.mockReturnValue(10);
    mocks.memberType = 'OWNER';
    mocks.queryTenantMembers.mockResolvedValue({ success: true, data: [] });
  });

  it('renders invite action for the current team', async () => {
    render(<TeamMembers />);

    expect(screen.getByText('团队成员')).toBeInTheDocument();
    await waitFor(() => {
      expect(
        screen.getByRole('button', { name: '邀请成员' }),
      ).toBeInTheDocument();
    });

    await waitFor(() => {
      expect(mocks.queryTenantMembers).toHaveBeenCalledWith(10);
    });
  });

  it('prompts users to select a team when there is no current tenant', () => {
    mocks.getCurrentTenantId.mockReturnValue(undefined);

    render(<TeamMembers />);

    expect(screen.getByText('请先在我的团队中选择当前创作团队')).toBeInTheDocument();
  });

  it('hides invite action without the team management menu for normal members', async () => {
    mocks.memberType = 'MEMBER';

    render(<TeamMembers />);

    expect(
      screen.queryByRole('button', { name: '邀请成员' }),
    ).not.toBeInTheDocument();
  });
});

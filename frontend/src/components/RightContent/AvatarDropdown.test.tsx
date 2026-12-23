import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { history, request } from '@umijs/max';
import { App } from 'antd';
import { useState } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AvatarDropdown } from './AvatarDropdown';

const mockUseModel = vi.hoisted(() => vi.fn());

vi.mock('@umijs/max', () => ({
  history: {
    push: vi.fn(),
    replace: vi.fn(),
  },
  useModel: mockUseModel,
  request: vi.fn(),
  useAccess: () => ({ canViewTeamManagement: true }),
}));

vi.mock('../HeaderDropdown', () => ({
  default: ({ children, menu }: any) => (
    <div>
      {children}
      {menu.items
        .filter((item: any) => item.key)
        .map((item: any) => (
          <button
            key={item.key}
            type="button"
            onClick={() => menu.onClick({ key: item.key })}
          >
            {item.label}
          </button>
        ))}
    </div>
  ),
}));

describe('AvatarDropdown', () => {
  beforeEach(() => vi.clearAllMocks());

  it('shows avatar and name in the account trigger', () => {
    mockUseModel.mockReturnValue({
      initialState: {
        currentTenantId: 1,
        currentUser: {
          name: 'yonghu67387',
          avatar: 'https://example.com/avatar.png',
        },
      },
      setInitialState: vi.fn(),
    });

    render(<AvatarDropdown>Trigger</AvatarDropdown>);

    expect(screen.getByAltText('yonghu67387')).toHaveAttribute(
      'src',
      'https://example.com/avatar.png',
    );
    expect(screen.getByText('yonghu67387')).toBeInTheDocument();
    expect(screen.queryByText('主题设置')).not.toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: '退出登录' }),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '团队设置' }));
    expect(history.push).toHaveBeenCalledWith('/team/settings');
  });

  it('opens the agreement without leaving the workspace or requiring a team', () => {
    mockUseModel.mockReturnValue({
      initialState: { currentUser: { name: '内部成员' } },
    });
    const open = vi.spyOn(window, 'open').mockReturnValue(null);
    try {
      render(<AvatarDropdown />);
      fireEvent.click(screen.getByText('使用协议'));
      expect(open).toHaveBeenCalledWith('/docs/user-agreement', '_blank', 'noopener,noreferrer');
      expect(history.push).not.toHaveBeenCalled();
    } finally {
      open.mockRestore();
    }
  });

  it('updates the signed-in profile in place without a team', async () => {
    mockUseModel.mockImplementation(() => {
      const [initialState, setInitialState] = useState({
        currentUser: { name: '旧昵称', phone: '13812345678', userid: '1038' },
        bootstrap: { user: { nickname: '旧昵称' }, session: {} },
      });
      return { initialState, setInitialState };
    });
    vi.mocked(request).mockResolvedValue({
      success: true,
      data: { nickname: '新昵称' },
    });
    render(
      <App>
        <AvatarDropdown />
      </App>,
    );
    expect(screen.queryByText('团队设置')).not.toBeInTheDocument();
    fireEvent.click(screen.getByText('个人设置'));
    expect(history.push).not.toHaveBeenCalled();
    const input = await screen.findByRole('textbox', { name: '用户昵称' });
    expect(input).toHaveValue('旧昵称');
    expect(screen.getByText('138****5678')).toBeInTheDocument();
    expect(screen.getByText('1038')).toBeInTheDocument();
    const save = screen.getByRole('button', { name: /保\s*存/ });
    expect(save).toBeDisabled();
    fireEvent.change(input, { target: { value: '   ' } });
    expect(save).toBeDisabled();
    fireEvent.change(input, { target: { value: ' 新昵称 ' } });
    fireEvent.click(save);
    await waitFor(() => expect(screen.getByText('新昵称')).toBeInTheDocument());
    expect(request).toHaveBeenCalledWith(
      '/api/auth/nickname',
      expect.objectContaining({
        method: 'PUT',
        data: { nickname: '新昵称' },
      }),
    );
  });

  it('does not offer personal changes during impersonation', () => {
    mockUseModel.mockReturnValue({
      initialState: {
        currentUser: { name: '被代登录用户' },
        bootstrap: { session: { impersonation: { administratorId: 1 } } },
      },
    });
    render(<AvatarDropdown />);
    expect(screen.queryByText('个人设置')).not.toBeInTheDocument();
    expect(screen.getByText('退出登录')).toBeInTheDocument();
  });
});

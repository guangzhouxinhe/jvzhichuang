import { fireEvent, render, screen } from '@testing-library/react';
import { App } from 'antd';
import { expect, it, vi } from 'vitest';
import ProjectArtStylePicker from './index';

const state = vi.hoisted(() => ({ roles: [] as string[] }));
vi.mock('@umijs/max', () => ({
  useModel: () => ({ initialState: { bootstrap: { platform: state } } }),
}));
vi.mock('@/pages/style-library/service', () => ({
  queryStyleCategories: async () => ({ data: ['3D风格'] }),
  queryStyleLibrary: async () => ({
    data: {
      total: 1,
      data: [
        {
          id: 1,
          name: '手绘',
          category: '3D风格',
          externalId: 'legacy',
          imageUrl: '/poster.jpg',
        },
      ],
    },
  }),
}));
vi.mock('./service', () => ({
  getStyleRules: async () => ({
    data: {
      common: '柔光',
      character: '发丝',
      scene: '透视',
      prop: '纹理',
      projectCount: 2,
    },
  }),
}));

function open(roles: string[]) {
  state.roles = roles;
  render(
    <App>
      <ProjectArtStylePicker
        value={{ visualStyle: '旧画风' }}
        onChange={vi.fn()}
      />
    </App>,
  );
  fireEvent.click(screen.getByRole('button', { name: '选择画风' }));
}

it('does not expose administrator actions to members', async () => {
  open([]);
  fireEvent.contextMenu(await screen.findByRole('button', { name: '手绘' }));
  expect(screen.queryByText('新增风格')).toBeNull();
  expect(screen.queryByText('修改风格')).toBeNull();
});

it('loads the four rules from the context menu and keeps the selected style', async () => {
  open(['PLATFORM_ADMIN']);
  expect(screen.getByText('新增风格')).toBeInTheDocument();
  fireEvent.contextMenu(await screen.findByRole('button', { name: '手绘' }));
  expect(await screen.findByText('删除风格')).toBeInTheDocument();
  fireEvent.click(screen.getByText('修改风格'));
  for (const text of ['柔光', '发丝', '透视', '纹理'])
    expect(await screen.findByDisplayValue(text)).toBeInTheDocument();
  expect(screen.getAllByText('旧画风').length).toBeGreaterThan(0);
});

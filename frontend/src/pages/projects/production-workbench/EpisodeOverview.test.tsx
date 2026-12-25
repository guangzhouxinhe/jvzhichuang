import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import EpisodeOverview from './EpisodeOverview';

const push = vi.hoisted(() => vi.fn());
vi.mock('@umijs/max', () => ({
  history: { push },
  useOutletContext: () => ({ project: { capabilities: { canEdit: true } } }),
}));
vi.mock('./StoryboardSetup', () => ({ default: () => null }));
vi.mock('./service', () => ({
  queryEpisodeOverview: async () => ({
    data: {
      episodes: [
        {
          episodeNo: 4,
          episodeId: 77,
          title: '暗中调查真相',
          total: 10,
          ready: 1,
          selected: true,
        },
        { episodeNo: 7, episodeId: 78, title: '招牌不丢', total: 0, ready: 0 },
      ],
      history: [],
    },
  }),
}));

it('opens the same editor from title and edit, and only the video page from play', async () => {
  render(<EpisodeOverview projectId={33} />);
  fireEvent.click(await screen.findByText('暗中调查真相'));
  fireEvent.click(screen.getByRole('button', { name: '编辑第4集' }));
  fireEvent.click(screen.getByRole('button', { name: '播放第4集' }));
  expect(push.mock.calls).toEqual([
    ['/projects/33/production-workbench/storyboard?episodeNo=4'],
    ['/projects/33/production-workbench/storyboard?episodeNo=4'],
    ['/projects/33/production-workbench/video?episodeNo=4&play=1'],
  ]);
  expect(screen.getByText('10 分镜 · 9 待制作')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '更多第4集' }));
  expect(await screen.findAllByRole('menuitem')).toHaveLength(2);
  expect(screen.getByText('积分消耗数据')).toBeInTheDocument();
  expect(screen.getByText('重新解析')).toBeInTheDocument();
});

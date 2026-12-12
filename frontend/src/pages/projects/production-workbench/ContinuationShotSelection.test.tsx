import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import ContinuationShotSelection from './ContinuationShotSelection';

it('shows reuse by default and requires an explicit regeneration choice', () => {
  const change = vi.fn();
  render(<ContinuationShotSelection projectId={2} shots={[
    { id: 9, episodeNo: 1, shotNo: 2, currentVideoResultId: 90 },
    { id: 10, episodeNo: 1, shotNo: 3, currentVideoResultId: null },
  ]} choices={[
    { storyboardId: 9, regenerate: false, breakBefore: false, keepAudio: false, sourceResultId: null },
    { storyboardId: 10, regenerate: false, breakBefore: false, keepAudio: false, sourceResultId: null },
  ]} disabled={false} onChange={change} />);
  expect(screen.getByText('复用当前视频')).toBeInTheDocument();
  expect(screen.getByText('待生成')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('checkbox', { name: '分镜2 重新生成' }));
  expect(change.mock.calls[0][0][0].regenerate).toBe(true);
  expect(change.mock.calls[0][0][1].storyboardId).toBe(10);
});

it('keeps breaks and reference audio explicit and locks controls during submission', () => {
  const change = vi.fn();
  const props = {
    projectId: 2, shots: [{ id: 10, episodeNo: 1, shotNo: 3 }],
    choices: [{ storyboardId: 10, regenerate: false, breakBefore: false, keepAudio: false, sourceResultId: 8 }],
    onChange: change,
  };
  const view = render(<ContinuationShotSelection {...props} disabled={false} />);
  fireEvent.click(screen.getByRole('checkbox', { name: '分镜3 独立镜头' }));
  expect(change.mock.calls[0][0][0]).toMatchObject({ breakBefore: true, sourceResultId: null });
  view.rerender(<ContinuationShotSelection {...props} disabled />);
  expect(screen.getByRole('checkbox', { name: '分镜3 保留参考音频' })).toBeDisabled();
});

it('can exclude and reselect a shot without losing its row', () => {
  const change = vi.fn();
  const props = { projectId: 2, shots: [{ id: 10, episodeNo: 1, shotNo: 3 }], disabled: false, onChange: change };
  const choice = { storyboardId: 10, regenerate: false, breakBefore: false, keepAudio: false, sourceResultId: null };
  const view = render(<ContinuationShotSelection {...props} choices={[choice]} />);
  fireEvent.click(screen.getByRole('checkbox', { name: '选择分镜3' }));
  expect(change).toHaveBeenLastCalledWith([]);
  view.rerender(<ContinuationShotSelection {...props} choices={[]} />);
  expect(screen.getByText('未选择')).toBeInTheDocument();
  expect(screen.getByRole('checkbox', { name: '分镜3 独立镜头' })).toBeDisabled();
  fireEvent.click(screen.getByRole('checkbox', { name: '选择分镜3' }));
  expect(change).toHaveBeenLastCalledWith([choice]);
  view.rerender(<ContinuationShotSelection {...props} choices={[]} disabled />);
  expect(screen.getByRole('checkbox', { name: '选择分镜3' })).toBeDisabled();
});

it('uses the immediate unselected predecessor rather than the previous selected shot', () => {
  const change = vi.fn();
  render(<ContinuationShotSelection projectId={2} shots={[
    { id: 11, episodeNo: 1, shotNo: 20 },
    { id: 9, episodeNo: 1, shotNo: 2, currentVideoResultId: 90 },
    { id: 10, episodeNo: 1, shotNo: 8, currentVideoResultId: 100 },
  ]} choices={[9, 11].map(storyboardId => ({ storyboardId, regenerate: false,
    breakBefore: false, keepAudio: false, sourceResultId: null }))} disabled={false} onChange={change} />);
  expect(screen.getByRole('alert')).toHaveTextContent('分镜20 缺少上一镜来源');
  fireEvent.click(screen.getByRole('checkbox', { name: '分镜20 使用上一镜当前版100' }));
  expect(change).toHaveBeenLastCalledWith(expect.arrayContaining([
    expect.objectContaining({ storyboardId: 11, sourceResultId: 100 }),
  ]));
});

it('clears an external source when its predecessor rejoins the run', () => {
  const change = vi.fn();
  render(<ContinuationShotSelection projectId={2} shots={[
    { id: 10, episodeNo: 1, shotNo: 8, currentVideoResultId: 100 },
    { id: 11, episodeNo: 1, shotNo: 20 },
  ]} choices={[{ storyboardId: 11, regenerate: false, breakBefore: false, keepAudio: true,
    sourceResultId: 100 }]} disabled={false} onChange={change} />);
  fireEvent.click(screen.getByRole('checkbox', { name: '选择分镜8' }));
  expect(change).toHaveBeenLastCalledWith(expect.arrayContaining([
    expect.objectContaining({ storyboardId: 10 }),
    expect.objectContaining({ storyboardId: 11, sourceResultId: null, keepAudio: true }),
  ]));
});

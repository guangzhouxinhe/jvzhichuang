import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import ContinuationSourceSelect from './ContinuationSourceSelect';

const sources = vi.hoisted(() => vi.fn());
vi.mock('./video-continuation-service', () => ({ videoContinuationApi: () => ({ sources }) }));

it('loads history only when opened and returns the explicitly selected result', async () => {
  sources.mockResolvedValue({ data: [{ resultId: 71, storyboardId: 8, shotNo: 2, selected: false }] });
  const change = vi.fn();
  render(<ContinuationSourceSelect projectId={2} storyboardId={9} value={null} disabled={false} onChange={change} />);
  expect(sources).not.toHaveBeenCalled();
  fireEvent.mouseDown(screen.getByRole('combobox'));
  fireEvent.click(await screen.findByText('分镜2 · 版本 #71'));
  expect(change).toHaveBeenCalledWith(71);
});

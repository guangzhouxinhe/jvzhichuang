import {
  cleanup,
  fireEvent,
  render,
  screen,
  within,
} from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import StoryboardVideoFailure from './StoryboardVideoFailure';

afterEach(cleanup);

it('places the dismiss button immediately below error details and closes without retrying', () => {
  const onClose = vi.fn();
  const onRetry = vi.fn();
  render(
    <StoryboardVideoFailure
      storyboardNo={8}
      message="Generation failed"
      onClose={onClose}
      onRetry={onRetry}
    />,
  );
  const details = screen.getByRole('button', { name: '查看分镜8错误详情' });
  const close = screen.getByRole('button', { name: '关闭分镜8视频错误' });
  expect(details.nextElementSibling).toBe(close);
  expect(close).toHaveAttribute('title', '关闭错误提示');
  fireEvent.click(close);
  expect(onClose).toHaveBeenCalledOnce();
  expect(onRetry).not.toHaveBeenCalled();
});

it('keeps technical errors in a details dialog and never retries while inspecting them', async () => {
  const onClose = vi.fn();
  render(
    <StoryboardVideoFailure
      storyboardNo={1}
      message="HTTP 400 Request id: example-123"
      onClose={onClose}
    >
      <span>图片1：角色参考图</span>
    </StoryboardVideoFailure>,
  );
  const region = screen.getByRole('region', { name: '分镜1视频生成错误' });
  expect(within(region).getByRole('alert')).toHaveTextContent('视频生成失败');
  expect(within(region).queryByText(/HTTP 400/)).not.toBeInTheDocument();
  fireEvent.click(
    within(region).getByRole('button', { name: '查看分镜1错误详情' }),
  );
  const details = await screen.findByRole('dialog');
  expect(details).toHaveTextContent('HTTP 400 Request id: example-123');
  expect(details).toHaveTextContent('图片1：角色参考图');
  expect(onClose).not.toHaveBeenCalled();
});

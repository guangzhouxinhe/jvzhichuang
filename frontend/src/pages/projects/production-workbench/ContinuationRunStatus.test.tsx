import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import ContinuationRunStatus from './ContinuationRunStatus';
import type { ContinuationRun } from './video-continuation-run-service';

it('blocks resume when the prepared tail material is unavailable', () => {
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 0,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [
            {
              position: 0,
              storyboardId: 9,
              status: 'WAITING',
              preparationUnavailable: true,
            },
          ],
        } as unknown as ContinuationRun
      }
      busy={false}
      onControl={vi.fn()}
      onReload={vi.fn()}
    />,
  );
  expect(
    screen.getByText('尾部片段素材已不可用，后续镜头已停止。'),
  ).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '继续队列' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '刷新队列' })).toBeEnabled();
  expect(screen.getByRole('button', { name: '取消队列' })).toBeEnabled();
});

it('offers preparation recovery instead of ordinary resume for a failed tail', () => {
  const retry = vi.fn();
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          episodeNo: 1,
          createdBy: 1,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 0,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [
            {
              position: 0,
              storyboardId: 9,
              status: 'WAITING',
              preparationFailed: true,
            },
          ],
        } as ContinuationRun
      }
      busy={false}
      onControl={vi.fn()}
      onReload={vi.fn()}
      onRetryPreparation={retry}
    />,
  );
  expect(screen.getByRole('button', { name: '继续队列' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '重试准备后继续生成' }));
  expect(retry).toHaveBeenCalledExactlyOnceWith(9);
});

it('keeps progress readable while disabling writes for a viewer', () => {
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: false,
          canGenerate: false,
          steps: [],
        } as unknown as ContinuationRun
      }
      busy={false}
      onControl={vi.fn()}
      onReload={vi.fn()}
    />,
  );
  expect(screen.getByRole('button', { name: '继续队列' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '取消队列' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '刷新队列' })).toBeEnabled();
});

it('requires explicit confirmation before retrying the displayed failed task', () => {
  const retry = vi.fn();
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [
            { storyboardId: 9, taskId: 91, position: 0, status: 'FAILED' },
          ],
        } as ContinuationRun
      }
      busy={false}
      onControl={vi.fn()}
      onReload={vi.fn()}
      onRetry={retry}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '镜头9 重试失败任务' }));
  expect(retry).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '确认重试任务91' }));
  expect(retry).toHaveBeenCalledExactlyOnceWith(9, 91);
});

it('requires cancellation confirmation and exposes pause for a running queue', () => {
  const control = vi.fn();
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'RUNNING',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [{ storyboardId: 9, position: 0, status: 'SUBMITTED' }],
        } as ContinuationRun
      }
      busy={false}
      onControl={control}
      onReload={vi.fn()}
    />,
  );
  expect(screen.getByText('已提交')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '暂停队列' }));
  expect(control).toHaveBeenCalledWith('PAUSE');
  fireEvent.click(screen.getByRole('button', { name: '取消队列' }));
  expect(control).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: '确认取消后续镜头' }));
  expect(control).toHaveBeenLastCalledWith('CANCEL');
});

it('blocks ordinary resume when a version conflict needs confirmation', () => {
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [{ storyboardId: 9, position: 0, status: 'RESULT_CONFLICT' }],
        } as ContinuationRun
      }
      busy={false}
      onControl={vi.fn()}
      onReload={vi.fn()}
    />,
  );
  expect(screen.getByRole('button', { name: '继续队列' })).toBeDisabled();
  expect(screen.getByText('选版冲突')).toBeInTheDocument();
  expect(screen.getByRole('status')).toHaveTextContent('先确认当前版或候选版');
});

it('passes the displayed selection for conflict confirmation instead of resuming', () => {
  const resolve = vi.fn();
  const control = vi.fn();
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [
            {
              storyboardId: 9,
              resultId: 91,
              position: 0,
              status: 'RESULT_CONFLICT',
            },
          ],
        } as ContinuationRun
      }
      selections={{ 9: 92 }}
      busy={false}
      onControl={control}
      onReload={vi.fn()}
      onResolve={resolve}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '镜头9 保留当前版' }));
  expect(resolve).toHaveBeenCalledWith(9, 92, false);
  expect(control).not.toHaveBeenCalled();
});

it.each([
  'FAILED',
  'CANCELED',
])('blocks ordinary resume for a %s step', (status) => {
  const control = vi.fn();
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [{ storyboardId: 9, position: 0, status }],
        } as ContinuationRun
      }
      busy={false}
      onControl={control}
      onReload={vi.fn()}
    />,
  );
  const resume = screen.getByRole('button', { name: '继续队列' });
  expect(resume).toBeDisabled();
  fireEvent.click(resume);
  expect(control).not.toHaveBeenCalled();
});

it('allows resuming reconciliation of an unknown submission without requesting a new task', () => {
  const control = vi.fn();
  render(
    <ContinuationRunStatus
      run={
        {
          id: 7,
          status: 'PAUSED',
          budgetLimit: 20,
          reservedPoints: 5,
          available: true,
          canEdit: true,
          canGenerate: true,
          steps: [{ storyboardId: 9, position: 0, status: 'SUBMIT_UNKNOWN' }],
        } as ContinuationRun
      }
      busy={false}
      onControl={control}
      onReload={vi.fn()}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '继续队列' }));
  expect(control).toHaveBeenCalledExactlyOnceWith('RESUME');
  expect(screen.getByRole('status')).toHaveTextContent('不会重新提交');
});

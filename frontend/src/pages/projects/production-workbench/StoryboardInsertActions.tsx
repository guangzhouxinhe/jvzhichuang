import { CopyOutlined, PlusOutlined } from '@ant-design/icons';
import { Button, Dropdown } from 'antd';
import { useRef, useState } from 'react';
import type { StoryboardInsertPosition } from './service';

export default function StoryboardInsertActions({ add, copy, disabled = false }: {
  disabled?: boolean;
  add: (position: StoryboardInsertPosition) => Promise<void>;
  copy: (position: StoryboardInsertPosition) => Promise<void>;
}) {
  const [open, setOpen] = useState<'add' | 'copy'>();
  const [pending, setPending] = useState(false);
  const submitting = useRef(false);
  const submit = async (action: 'add' | 'copy', position: StoryboardInsertPosition) => {
    if (submitting.current || disabled) return;
    submitting.current = true;
    setOpen(undefined);
    setPending(true);
    try { await (action === 'add' ? add : copy)(position); }
    finally { submitting.current = false; setPending(false); }
  };
  return <>
    {(['add', 'copy'] as const).map((action) => (
      <Dropdown key={action} trigger={['click']} placement="bottomRight" autoAdjustOverflow
        open={open === action && !disabled} disabled={pending || disabled}
        onOpenChange={(visible) => setOpen(visible ? action : undefined)}
        menu={{ items: [
          { key: 'BEFORE', label: action === 'add' ? '在当前分镜前新增' : '复制到当前分镜前' },
          { key: 'AFTER', label: action === 'add' ? '在当前分镜后新增' : '复制到当前分镜后' },
        ], onClick: ({ key }) => { void submit(action, key as StoryboardInsertPosition); } }}>
        <Button type="text" size="small" disabled={pending || disabled}
          icon={action === 'add' ? <PlusOutlined /> : <CopyOutlined />}
          aria-label={action === 'add' ? '新增分镜' : '复制分镜'}
          title={action === 'add' ? '新增分镜' : '复制分镜'}
          onKeyDown={(event) => { if (event.key === 'Escape') setOpen(undefined); }} />
      </Dropdown>
    ))}
  </>;
}

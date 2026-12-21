import type { InputRef } from 'antd';
import { App, Avatar, Input, Modal, Typography } from 'antd';
import { useId, useRef, useState } from 'react';
import { updateMyNickname } from '@/services/account-team/auth';
import type { LayoutCurrentUser } from '@/services/account-team/types';

type Props = {
  user: LayoutCurrentUser;
  onClose: () => void;
  onSaved: (nickname: string) => void;
};

export default function PersonalSettings({ user, onClose, onSaved }: Props) {
  const { message } = App.useApp();
  const id = useId();
  const input = useRef<InputRef>(null);
  const [draft, setDraft] = useState(user.name ?? '');
  const [saving, setSaving] = useState(false);
  const nickname = draft.trim();
  const valid =
    nickname.length > 0 && nickname.length <= 64 && nickname !== user.name;
  const phone = user.phone?.match(/^(\d{3})\d{4}(\d{4})$/);

  const save = async () => {
    if (saving || !valid) return;
    setSaving(true);
    try {
      const { data } = await updateMyNickname(nickname);
      onSaved(data.nickname);
      message.success('昵称已更新');
    } catch {
      // The request handler displays the error. Keep the draft for retry.
      setSaving(false);
    }
  };

  return (
    <Modal
      open
      centered
      width={640}
      title="个人设置"
      okText="保存"
      cancelText="取消"
      confirmLoading={saving}
      okButtonProps={{ disabled: !valid }}
      cancelButtonProps={{ disabled: saving }}
      closable={!saving}
      onCancel={() => !saving && onClose()}
      onOk={save}
      afterOpenChange={(open) => {
        if (open) input.current?.focus({ cursor: 'all' });
      }}
    >
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: 32,
          padding: '22px 16px',
        }}
      >
        <Avatar
          size={72}
          src={user.avatar}
          style={{ background: '#234753', color: '#78f0e2', fontSize: 30 }}
        >
          {Array.from(nickname || user.name || '')[0]}
        </Avatar>
        <div
          style={{
            display: 'grid',
            flex: 1,
            gridTemplateColumns: '72px minmax(0, 1fr)',
            gap: '18px 16px',
            alignItems: 'center',
            minWidth: 0,
          }}
        >
          <label htmlFor={id} style={{ textAlign: 'right' }}>
            用户昵称
          </label>
          <Input
            ref={input}
            id={id}
            value={draft}
            maxLength={64}
            showCount
            placeholder="请输入昵称"
            disabled={saving}
            status={nickname ? undefined : 'error'}
            onChange={(event) => setDraft(event.target.value)}
            onPressEnter={(event) => {
              if (!event.nativeEvent.isComposing) void save();
            }}
          />
          <span style={{ textAlign: 'right' }}>登录手机</span>
          <span>{phone ? `${phone[1]}****${phone[2]}` : '-'}</span>
          <span style={{ textAlign: 'right' }}>用户 ID</span>
          <Typography.Text copyable={!!user.userid}>
            {user.userid ?? '-'}
          </Typography.Text>
        </div>
      </div>
    </Modal>
  );
}

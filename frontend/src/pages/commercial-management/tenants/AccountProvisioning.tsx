import { useModel } from '@umijs/max';
import { Alert, Button, Checkbox, Form, Input, Modal, Select } from 'antd';
import { useRef, useState } from 'react';
import { findProvisionedAccount, provisionAccount, type ProvisionAccount, type ProvisionedAccount } from './accountService';
import { grantErrorMessage } from './grantService';
import AccountPasswordReset from './AccountPasswordReset';

type Values = ProvisionAccount & { createTeam?: boolean };

export default function AccountProvisioning({ onCreated }: { onCreated: () => void }) {
  const { initialState } = useModel('@@initialState');
  const [mode, setMode] = useState<'create' | 'lookup'>();
  const [form] = Form.useForm<Values>();
  const createTeam = Form.useWatch('createTeam', form);
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  const [error, setError] = useState<string>();
  const [account, setAccount] = useState<ProvisionedAccount>();
  // Role checks do not depend on team membership, so account-only administrators can use this entry.
  const allowed = initialState?.bootstrap?.platform.roles.includes('PLATFORM_ADMIN') === true
    && !initialState?.bootstrap?.session?.impersonation;
  if (!allowed) return null;

  const open = (next: 'create' | 'lookup') => {
    form.resetFields(); setError(undefined); setAccount(undefined); setMode(next);
  };
  const submit = async (values: Values) => {
    if (submitting.current) return;
    submitting.current = true; setBusy(true); setError(undefined); setAccount(undefined);
    try {
      if (mode === 'lookup') {
        const response = await findProvisionedAccount(values.mobile);
        if (!response.success) throw new Error('查询失败，请重试');
        setAccount(response.data);
      } else {
        const response = await provisionAccount({ mobile: values.mobile, nickname: values.nickname,
          password: values.password, ...(values.createTeam ? { tenant: values.tenant } : {}) });
        if (!response.success) throw new Error('开户失败，请重试');
        // Credentials stay only in the submitted form, then are discarded rather than echoed or stored.
        form.resetFields(); setAccount(response.data.account); onCreated();
      }
    } catch (failure) { setError(grantErrorMessage(failure)); }
    finally { submitting.current = false; setBusy(false); }
  };

  return <>
    <Button onClick={() => open('lookup')}>查询账号</Button>
    <Button type="primary" onClick={() => open('create')}>创建账号</Button>
    <Modal open={Boolean(mode)} title={mode === 'create' ? '创建账号' : '按手机号查询账号'}
      onCancel={() => { if (!submitting.current) { form.resetFields(); setMode(undefined); } }}
      footer={null} destroyOnHidden closable={!busy} keyboard={!busy} mask={{ closable: false }}>
      <p>手机号用于登录和邀请匹配，不发送短信。请人工核实使用者身份，并单独交付初始密码和邀请链接。</p>
      {account && <Alert type="success" showIcon title={mode === 'create' ? '账号已创建' : '已找到账号'}
        description={`账号 ${account.id} · ${account.nickname} · ${account.mobile} · ${account.status === 'ACTIVE' ? '已启用' : '已停用'}。加入已有团队请由团队成员发送邀请链接。`} />}
      {error && <Alert type="error" showIcon title={error} />}
      <Form form={form} layout="vertical" onFinish={(values) => void submit(values)} disabled={busy}
        preserve={false} scrollToFirstError={{ focus: true }}>
        <Form.Item name="mobile" label="手机号" rules={[{ required: true, pattern: /^1\d{10}$/, message: '请输入 11 位手机号' }]}>
          <Input inputMode="tel" autoComplete="off" maxLength={11} />
        </Form.Item>
        {mode === 'create' && <>
          <Form.Item name="nickname" label="昵称" rules={[{ required: true, whitespace: true, max: 64, message: '请输入 1–64 字昵称' }]}>
            <Input maxLength={64} />
          </Form.Item>
          <Form.Item name="password" label="初始密码" extra="为每个账号设置独立密码，创建后不再显示。"
            rules={[{ required: true, whitespace: true, min: 8, max: 64, message: '请输入 8–64 字符密码' }]}>
            <Input.Password autoComplete="new-password" maxLength={64} />
          </Form.Item>
          <Form.Item name="createTeam" valuePropName="checked"><Checkbox>同时创建独立团队</Checkbox></Form.Item>
          {createTeam && <>
            <Form.Item name={['tenant', 'name']} label="团队名称" rules={[{ required: true, whitespace: true, min: 2, max: 50, message: '请输入 2–50 字团队名称' }]}>
              <Input maxLength={50} />
            </Form.Item>
            <Form.Item name={['tenant', 'type']} label="团队类型" rules={[{ required: true, message: '请选择团队类型' }]}>
              <Select options={[{ value: 'STUDIO', label: '工作室' }, { value: 'PERSONAL', label: '个人' }]} />
            </Form.Item>
          </>}
        </>}
        <Button type="primary" htmlType="submit" loading={busy}>{mode === 'create' ? '确认创建' : '查询'}</Button>
      </Form>
      {/* Key by account so switching lookup targets discards the previous reset form. */}
      {mode === 'lookup' && account && <AccountPasswordReset key={account.id} account={account} />}
    </Modal>
  </>;
}

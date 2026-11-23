import { request } from '@umijs/max';
import { Alert, Button, Form, Input } from 'antd';
import { useRef, useState } from 'react';
import type { ProvisionedAccount } from './accountService';
import { grantErrorMessage } from './grantService';
import type { ApiResponse } from './service';

export default function AccountPasswordReset({ account }: { account: ProvisionedAccount }) {
  const [form] = Form.useForm<{ password: string }>();
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string>();
  const submitting = useRef(false);

  const reset = async ({ password }: { password: string }) => {
    if (submitting.current) return;
    submitting.current = true; setBusy(true); setDone(false); setError(undefined);
    try {
      // Reuse the authenticated CSRF pipeline; never store or echo the submitted password.
      const response = await request<ApiResponse<void>>(`/api/platform/accounts/${account.id}/password-reset`, {
        method: 'POST', data: { password }, skipErrorHandler: true,
      });
      if (!response.success) throw new Error('重置失败，请重试');
      form.resetFields(); setDone(true);
    } catch (failure) { setError(grantErrorMessage(failure)); }
    finally { submitting.current = false; setBusy(false); }
  };

  return <section aria-label="重置账号密码">
    <h3>重置 {account.nickname} 的密码</h3>
    <p>手机号：{account.mobile}。确认后该账号的已有登录会话将失效，请人工交付新密码；若重置自己的账号，需要重新登录。</p>
    {done && <Alert type="success" showIcon title="密码已重置，旧会话已撤销" />}
    {error && <Alert type="error" showIcon title={error} />}
    <Form form={form} layout="vertical" disabled={busy} onFinish={(values) => void reset(values)}
      scrollToFirstError={{ focus: true }}>
      <Form.Item name="password" label="新密码" rules={[{ required: true, whitespace: true, min: 8, max: 64, message: '请输入 8–64 字符密码' }]}>
        <Input.Password autoComplete="new-password" maxLength={64} />
      </Form.Item>
      <Button danger htmlType="submit" loading={busy}>确认重置并撤销会话</Button>
    </Form>
  </section>;
}

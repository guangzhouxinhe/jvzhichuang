import { Typography } from 'antd';
import { useRegistrationCapability } from '@/services/registration-capability';

export function InvitationDeliveryHint() {
  const registration = useRegistrationCapability();
  // Invitations are manually delivered; disabling registration must not suggest SMS was sent.
  return <p>邀请不会发送短信，请在邀请管理中复制链接并交付给对方。
    {registration === 'disabled' && '若手机号尚未开户，请先联系平台管理员创建账号，再用该手机号和密码登录接受邀请。'}
  </p>;
}

export function InvitationLink({ token }: { token: string }) {
  const url = `${window.location.origin}/team/invitations/${encodeURIComponent(token)}`;
  // Sharing the URL does not bypass the authenticated phone-number match on acceptance.
  return <Typography.Text copyable={{ text: url }}>复制邀请链接</Typography.Text>;
}

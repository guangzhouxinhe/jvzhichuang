import { Link } from '@umijs/max';
import { useRegistrationCapability } from '@/services/registration-capability';

export default function RegistrationEntry() {
  const state = useRegistrationCapability();
  if (state === 'enabled') {
    return <Link to="/user/register" style={{ color: '#202124', fontSize: 14 }}>注册账号</Link>;
  }
  // Keep the existing login form usable even when the capability request fails.
  if (state === 'disabled') return <span>账号由管理员开通；收到邀请但尚未开户，请先联系管理员</span>;
  return null;
}

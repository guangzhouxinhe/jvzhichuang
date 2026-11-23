import { Link } from '@umijs/max';
import { useRegistrationCapability } from '@/services/registration-capability';

export default function RegistrationEntry() {
  const state = useRegistrationCapability();
  if (state === 'enabled') {
    return <Link to="/user/register" style={{ color: '#202124', fontSize: 14 }}>注册账号</Link>;
  }
  // Keep the existing login form usable even when the capability request fails.
  if (state === 'disabled') return <span>账号由管理员开通</span>;
  return null;
}

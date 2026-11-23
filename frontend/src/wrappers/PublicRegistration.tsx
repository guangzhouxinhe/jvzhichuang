import { Link, Outlet } from '@umijs/max';
import AuthPageLayout from '@/pages/user/components/AuthPageLayout';
import { useRegistrationCapability } from '@/services/registration-capability';

export default function PublicRegistration() {
  const state = useRegistrationCapability();
  // Gate direct URLs before mounting the legacy registration form and its side effects.
  if (state === 'enabled') return <Outlet />;
  return (
    <AuthPageLayout>
      <p role="status">
        {state === 'loading' ? '正在确认注册状态…' : state === 'disabled'
          ? '暂不开放自行注册，请联系管理员开通账号。'
          : '暂时无法确认注册状态，请稍后刷新重试。'}
      </p>
      <Link to="/user/login">返回登录</Link>
    </AuthPageLayout>
  );
}

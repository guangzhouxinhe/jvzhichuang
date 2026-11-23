import { Link, Outlet } from '@umijs/max';
import { useExternalCapabilities } from '@/services/external-capabilities';

export default function OnlinePayments() {
  const capability = useExternalCapabilities();
  // Do not mount the recharge page or its polling effects when direct URL access is disabled.
  if (capability.payments) return <Outlet />;
  return <main><p role="status">{capability.loading ? '正在确认支付状态…' : capability.failed
    ? '暂时无法确认支付状态，请稍后刷新重试。' : '暂不开放在线充值，请联系平台管理员分配额度。'}</p>
    <Link to="/">返回首页</Link></main>;
}

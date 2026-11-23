import { request } from '@umijs/max';
import { useEffect, useState } from 'react';

type Capabilities = { onlinePaymentsEnabled: boolean; wechatEnabled: boolean };
export function useExternalCapabilities() {
  const [capabilities, setCapabilities] = useState<Capabilities>();
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let active = true;
    request<{ success: boolean; data: Capabilities }>('/api/public/capabilities', { skipErrorHandler: true, timeout: 10000 })
      .then((response) => {
        if (!response.success || typeof response.data?.onlinePaymentsEnabled !== 'boolean'
          || typeof response.data?.wechatEnabled !== 'boolean') throw new Error('Invalid capabilities');
        if (active) setCapabilities(response.data);
      }).catch(() => { if (active) setFailed(true); });
    return () => { active = false; };
  }, []);
  // Unknown capabilities cannot expose external actions; local data remains usable.
  return { payments: capabilities?.onlinePaymentsEnabled === true,
    wechat: capabilities?.wechatEnabled === true, loading: !capabilities && !failed, failed };
}

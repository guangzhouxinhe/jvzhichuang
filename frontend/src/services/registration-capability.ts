import { request } from '@umijs/max';
import { useEffect, useState } from 'react';

export type RegistrationState = 'loading' | 'enabled' | 'disabled' | 'error';

export function useRegistrationCapability() {
  const [state, setState] = useState<RegistrationState>('loading');

  useEffect(() => {
    let active = true;
    request<{ success: boolean; data: { registrationEnabled: boolean } }>(
      '/api/public/capabilities',
      { skipErrorHandler: true, timeout: 10000 },
    ).then(
      (response) => {
        if (!active) return;
        if (!response.success || typeof response.data?.registrationEnabled !== 'boolean') {
          setState('error');
          return;
        }
        setState(response.data.registrationEnabled ? 'enabled' : 'disabled');
      },
      () => { if (active) setState('error'); },
    );
    return () => { active = false; };
  }, []);

  // Unknown availability must not expose registration, but must never prevent password login.
  return state;
}

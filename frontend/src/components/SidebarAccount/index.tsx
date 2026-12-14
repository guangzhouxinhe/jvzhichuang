import { WalletOutlined } from '@ant-design/icons';
import { history } from '@umijs/max';
import { useExternalCapabilities } from '@/services/external-capabilities';
import { useEffect, useState } from 'react';
import { queryTeamPointAccount } from '@/services/account-team/points';
import type { LayoutCurrentUser } from '@/services/account-team/types';
import { formatPoints } from '@/utils/points';
import { AvatarDropdown } from '../RightContent/AvatarDropdown';
import MessageCenterEntry from './MessageCenterEntry';
import DownloadCenterEntry from './DownloadCenterEntry';

type SidebarAccountProps = {
  hideUtilities?: boolean;
  currentUser?: LayoutCurrentUser;
  currentTenantId?: number;
};

const SidebarAccount = ({ currentUser, currentTenantId, hideUtilities }: SidebarAccountProps) => {
  const { payments } = useExternalCapabilities();
  const [pointAccount, setPointAccount] = useState<{ tenantId: number; balance: number }>();

  useEffect(() => {
    let disposed = false;
    const refreshBalance = async () => {
      const tenantId = currentTenantId;
      if (!tenantId) {
        if (!disposed) setPointAccount(undefined);
        return;
      }
      try {
        const result = await queryTeamPointAccount(tenantId);
        if (!disposed) setPointAccount({ tenantId, balance: result.data.balance });
      } catch {
        if (!disposed) setPointAccount(undefined);
      }
    };

    void refreshBalance();
    window.addEventListener('focus', refreshBalance);
    return () => {
      disposed = true;
      window.removeEventListener('focus', refreshBalance);
    };
  }, [currentTenantId]);

  if (!currentUser) {
    return null;
  }

  const balance = pointAccount?.tenantId === currentTenantId ? pointAccount?.balance : undefined;
  const formattedBalance =
    balance === undefined ? '-' : formatPoints(balance);

  return (
    <div className="ant-short-sidebar-account">
      {!hideUtilities && <DownloadCenterEntry />}
      {!hideUtilities && <MessageCenterEntry key={currentUser.userid} />}
      {currentTenantId && <button
        aria-label={`团队积分 ${formattedBalance}${payments ? '，前往充值中心' : ''}`}
        disabled={!payments}
        className="ant-short-sidebar-points"
        // Keep the balance visible while the server capability disables the purchase action.
        onClick={() => { if (payments) history.push('/recharge'); }}
        type="button"
      >
        <span className="ant-short-sidebar-points-icon">
          <WalletOutlined />
        </span>
        <span>团队积分</span>
        <span className="ant-short-sidebar-points-separator">·</span>
        <span className="ant-short-sidebar-points-value">
          {formattedBalance}
        </span>
      </button>}
      <AvatarDropdown
        overlayClassName="ant-short-sidebar-account-menu"
        placement="topLeft"
        triggerClassName="ant-short-sidebar-profile"
      />
    </div>
  );
};

export default SidebarAccount;

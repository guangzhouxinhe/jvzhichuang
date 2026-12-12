import { Modal, type ModalProps } from 'antd';
import { useRef } from 'react';
import type { PointEstimate, PointEstimateOperation } from '@/services/point-estimate';
import usePointEstimate from './usePointEstimate';
import { PointEstimateButtonView } from '.';

export default function PointEstimateModal({
  operations,
  tenantId,
  onOk,
  ...props
}: Omit<ModalProps, 'onOk'> & {
  operations: PointEstimateOperation[] | undefined;
  tenantId?: number;
  onOk?: (event: Parameters<NonNullable<ModalProps['onOk']>>[0], estimate?: PointEstimate) => void;
}) {
  const open = useRef(props.open);
  open.current = props.open;
  const quote = usePointEstimate(operations, {
    tenantId,
    enabled:
      Boolean(props.open) &&
      !props.confirmLoading &&
      !props.okButtonProps?.disabled &&
      !props.okButtonProps?.loading,
  });
  const confirm: ModalProps['onOk'] = (event) => {
    if (open.current) onOk?.(event, quote.estimate);
  };
  return (
    <Modal
      {...props}
      onOk={confirm}
      footer={(_, { CancelBtn }) => (
        <>
          <CancelBtn />
          <PointEstimateButtonView
            type="primary"
            {...props.okButtonProps}
            quote={quote}
            loading={props.confirmLoading || props.okButtonProps?.loading}
            onClick={(event) => confirm(event as Parameters<NonNullable<ModalProps['onOk']>>[0])}
          >
            {props.okText || '确定'}
          </PointEstimateButtonView>
        </>
      )}
    />
  );
}

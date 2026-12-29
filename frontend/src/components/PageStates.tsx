import { Button, Result, Spin } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import type { ReactNode } from 'react';
import type { ApiRequestError } from '../api/client';

export function LoadingBlock({ text = '正在读取本地快照…' }: { text?: string }) {
  return (
    <div className="state-block" role="status" aria-live="polite">
      <Spin />
      <span>{text}</span>
    </div>
  );
}

export function ErrorBlock({ error, onRetry, extra }: {
  error: ApiRequestError;
  onRetry?: () => void;
  extra?: ReactNode;
}) {
  return (
    <div className="state-block state-error" role="alert">
      <Result
        status="warning"
        title="本地数据读取失败"
        subTitle={`${error.message}${error.code ? `（${error.code}）` : ''}`}
        extra={[
          onRetry && (
            <Button key="retry" type="primary" icon={<ReloadOutlined />} onClick={onRetry}>
              重新加载
            </Button>
          ),
          extra,
        ]}
      />
    </div>
  );
}

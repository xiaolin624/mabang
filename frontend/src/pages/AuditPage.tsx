import { useEffect, useState } from 'react';
import { Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { AuditOutlined, SafetyCertificateOutlined } from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { AuditEvent, Page } from '../api/types';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

const ACTION_LABELS: Record<string, string> = {
  PERMISSION_DENIED_WRITE: '只读角色写操作被拒绝',
  PERMISSION_DENIED_ACTION: '角色越权操作被拒绝',
  REPLENISHMENT_OVERRIDE: '补货数量覆盖',
  SOURCE_CONFIRMED: '采购人工确认货源',
  OFFER_BOUND_TO_SKU: '绑定真实 1688 货源',
  INTERNAL_SKU_CREATED_FROM_OFFER: '从真实货源创建内部 SKU',
  PURCHASE_ORDER_CREATED: '创建采购单',
  SIMULATED_PLATFORM_ORDER_PLACED: '模拟下单（生成待拉取平台订单）',
  SIMULATED_PLATFORM_ORDER_PULLED: '订单拉取（模拟视为已支付并记录预付款）',
  SIMULATED_SUPPLIER_SHIPMENT_DECLARED: '模拟供应商发货（声明发货批次）',
  WAREHOUSE_RECEIPT_CONFIRMED: '仓库确认实收（未验收）',
  WAREHOUSE_ACCEPTANCE_RECORDED: '仓库录入验收（合格 / 残次）',
  DAMAGED_DISCREPANCY_CREATED: '验收残次自动生成到货破损差异',
  WAREHOUSE_LISTING_RECORDED: '仓库上架（待上架转可卖）',
  STORE_INVENTORY_RECOVERED: '店铺库存恢复（断货变在售）',
  SHORT_DISCREPANCY_CREATED: '采购创建未发差异',
  DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED: '差异处理为退款、不补发',
  SUPPLIER_REFUND_ARRIVAL_CONFIRMED: '财务确认退款到账（模拟）',
  PURCHASE_ORDER_CLOSED: '采购单自动关闭（终态）',
  AI_IMAGE_SEARCH: '以图找货（AI 候选与来源）',
  SNAPSHOT_IMPORTED: '真实快照导入',
  SNAPSHOT_IMPORT_REPLAYED: '真实快照导入幂等重放',
  OPS_IMPORT_DENIED: '运维导入尝试被拒绝',
};

/**
 * 审计事件（T1 基础）：记录服务端拒绝的只读角色写请求；完整业务时间线由后续 ticket 扩展。
 */
export default function AuditPage() {
  const { operatorId } = useOperator();
  const [data, setData] = useState<Page<AuditEvent> | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [page, setPage] = useState(1);
  const [size, setSize] = useState(20);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<Page<AuditEvent>>('/api/audit-events', operatorId, { page, size })
      .then((result) => {
        if (!cancelled) {
          setData(result);
        }
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setError(asApiError(requestError));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, page, size, reloadTick]);

  const columns: ColumnsType<AuditEvent> = [
    {
      title: '发生时间',
      key: 'occurredAt',
      width: 176,
      render: (_, item) => <span>{formatDateTime(item.occurredAt)}</span>,
    },
    {
      title: '操作人 / 角色',
      key: 'operator',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="supplier-name">{item.operator.name}</span>
          <span className="mini-note">{item.operator.roleLabel}（{item.operator.role}）</span>
        </div>
      ),
    },
    {
      title: '动作',
      key: 'action',
      width: 190,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{ACTION_LABELS[item.action] ?? item.action}</span>
          <span className="mini-note mono">{item.action}</span>
        </div>
      ),
    },
    {
      title: '对象',
      key: 'objectId',
      render: (_, item) => (
        <div className="stack-cell">
          <code className="hash">{item.objectId}</code>
          <span className="mini-note">{item.objectType}</span>
        </div>
      ),
    },
    {
      title: '摘要',
      key: 'summary',
      width: 230,
      render: (_, item) => <span>{item.summary}</span>,
    },
    {
      title: '来源',
      key: 'source',
      width: 130,
      render: (_, item) => <span className="mini-note">{item.source}</span>,
    },
  ];

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">审计事件 · 采购 / 仓库 / 财务 / 店铺 / 运维导入 · 统一时间线读取同一张审计事件表</div>
          <h1 className="page-title">审计事件</h1>
          <p className="page-subtitle">
            服务端以追加方式记录关键动作：操作人、角色、时间、对象、摘要与来源。记录只读角色的写请求被拒绝事件、
            采购对补货建议数量的覆盖（原建议、新数量与原因），采购人工确认货源、绑定真实货源与从真实货源创建内部 SKU，
            采购单创建（冻结单价、仓库分配、T4 覆盖原因与来源快照），以及 T6 的模拟下单与订单拉取
            （模拟平台动作，记录整单金额、平台已付数量与预付款，不代表真实交易或真实付款）；
            T7–T12 的模拟发货、仓库实收、验收、残次差异、上架与店铺恢复、未发差异、退款不补发、退款到账与采购单关闭，
            以及 T13 的以图找货候选来源、货源确认、绑定与建档都追加在同一张审计事件表中。
            目录、总览、统一时间线、店铺、补货建议、供应商比较、采购单与财务视图的只读浏览不写入审计。
          </p>
        </div>
      </div>

      <section className="panel">
        <div className="panel-head">
          <h2 className="panel-title">
            <AuditOutlined />
            审计事件列表
            <span className="count-chip">{data?.total ?? '—'} 条</span>
          </h2>
          <span className="panel-hint"><SafetyCertificateOutlined /> 来源值 SERVER_POLICY 表示由服务端授权守卫产生</span>
        </div>

        {error && !data ? (
          <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
        ) : !data ? (
          <LoadingBlock text="正在读取审计事件…" />
        ) : (
          <Table<AuditEvent>
            rowKey="id"
            columns={columns}
            dataSource={data.items}
            scroll={{ x: 1000 }}
            pagination={{
              current: data.page,
              pageSize: size,
              total: data.total,
              showSizeChanger: true,
              pageSizeOptions: ['10', '20', '50'],
              showTotal: (total, range) => `${range[0]}-${range[1]} / 共 ${total} 条`,
              onChange: (nextPage, nextSize) => {
                if (nextSize !== size) {
                  setSize(nextSize);
                  setPage(1);
                } else {
                  setPage(nextPage);
                }
              },
            }}
            locale={{
              emptyText: (
                <div className="empty-state">
                  <div className="empty-title">暂无审计事件</div>
                  <div className="empty-note">
                    当前演示会话中还没有审计事件。老板和店铺是只读角色，任何写操作都会被拒绝；采购覆盖补货数量时，
                    原建议、新数量与原因也会记录在这里。
                  </div>
                </div>
              ),
            }}
          />
        )}
      </section>
    </div>
  );
}

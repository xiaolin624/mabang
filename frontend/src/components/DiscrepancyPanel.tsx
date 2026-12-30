import { useEffect, useMemo, useState } from 'react';
import { Button, InputNumber, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { LockOutlined } from '@ant-design/icons';
import { apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  DiscrepancyItem,
  PurchaseOrderDetail,
  PurchaseOrderDiscrepancyActionResult,
} from '../api/types';
import { formatDateTime } from '../utils/format';

/**
 * T11 差异处理面板：未发（SHORT）差异由采购对未发余量创建；SHORT 与验收自动生成的到货破损（DAMAGED）
 * 都只能处理为「退款、不补发」。确认 SHORT 会取消对应未发数量，确认 DAMAGED 数量仍留在残次品库存桶；
 * 两类确认后都形成供应商待退，不能撤回或重复处理。所有数量上限、金额与状态由服务端校验/计算。
 */
export function DiscrepancyPanel({
  order,
  operatorId,
  canCreateShort,
  canProcess,
  roleLabel,
  readOnly,
  onUpdated,
}: {
  order: PurchaseOrderDetail;
  operatorId: string | null;
  canCreateShort: boolean;
  canProcess: boolean;
  roleLabel: string;
  readOnly: boolean;
  onUpdated: (order: PurchaseOrderDetail, message: string) => void;
}) {
  const [lineId, setLineId] = useState<string>('');
  const [quantity, setQuantity] = useState<number | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);

  const selectedLine = useMemo(
    () => order.lines.find((line) => String(line.lineId) === lineId) ?? order.lines[0] ?? null,
    [order.lines, lineId],
  );

  useEffect(() => {
    if (!selectedLine || String(selectedLine.lineId) === lineId) {
      return;
    }
    setLineId(String(selectedLine.lineId));
  }, [selectedLine, lineId]);

  const orderPaid = order.platformOrder?.status === 'PAID';
  const declaredOnLine = selectedLine?.shipmentSummary.declaredShippedQuantity ?? 0;
  const unshippedOnLine = selectedLine?.shipmentSummary.unshippedRemainingQuantity ?? 0;
  const pendingShortOnLine = selectedLine?.shortReservation.pendingShortQuantity ?? 0;
  const availableToCreateShortOnLine =
    selectedLine?.shortReservation.availableToCreateShortQuantity ?? 0;
  const stateReason = !selectedLine
    ? '当前采购单没有采购行，不能创建未发差异。'
    : order.closed
      ? '采购单已关闭，不能创建或处理差异。'
      : order.platformOrder === null
        ? '尚未模拟下单，不能创建未发差异；请先由采购执行「模拟下单」与「订单拉取」。'
        : !orderPaid
          ? '模拟平台订单待拉取（尚未视为已支付），不能创建未发差异；请先完成「订单拉取」。'
          : declaredOnLine <= 0
            ? '该采购行尚无供应商声明发货，发货前不能创建未发差异；请先创建模拟供应商发货批次。'
            : unshippedOnLine <= 0
              ? '该采购行未发余量为 0，不能创建未发差异。'
              : availableToCreateShortOnLine <= 0
                ? `该采购行未发余量 ${unshippedOnLine} 个已被待处理（PENDING）未发差异预占 ${pendingShortOnLine} 个（尚未取消，不是已取消未发），当前可创建未发差异余量 0 个；请先由采购处理待处理未发差异（退款、不补发），不能重复创建。`
                : null;
  const canOperateCreate = canCreateShort && !order.closed && stateReason === null && busy === null;

  async function createShort() {
    if (!operatorId || !selectedLine || quantity === null || busy) {
      return;
    }
    setBusy('create');
    setError(null);
    try {
      const result = await apiPost<PurchaseOrderDiscrepancyActionResult>(
        `/api/purchase-orders/${encodeURIComponent(order.purchaseOrderId)}/discrepancies`,
        operatorId,
        { lineId: selectedLine.lineId, quantity, discrepancyType: 'SHORT' },
      );
      setQuantity(null);
      onUpdated(result.purchaseOrder, result.message);
    } catch (requestError: unknown) {
      setError(asApiError(requestError));
    } finally {
      setBusy(null);
    }
  }

  async function process(item: DiscrepancyItem) {
    if (!operatorId || busy) {
      return;
    }
    setBusy(item.discrepancyId);
    setError(null);
    try {
      const result = await apiPost<PurchaseOrderDiscrepancyActionResult>(
        `/api/purchase-orders/${encodeURIComponent(order.purchaseOrderId)}/discrepancies/${encodeURIComponent(item.discrepancyId)}/process`,
        operatorId,
        { processingType: 'REFUND_NO_REPLACEMENT' },
      );
      onUpdated(result.purchaseOrder, result.message);
    } catch (requestError: unknown) {
      setError(asApiError(requestError));
    } finally {
      setBusy(null);
    }
  }

  const columns: ColumnsType<DiscrepancyItem> = [
    {
      title: '差异编号 / 状态',
      key: 'discrepancy',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.discrepancyId}</span>
          <span className={item.status === 'PROCESSED' ? 'pill pill-ok' : 'pill pill-amber'}>
            {item.statusLabel}
          </span>
        </div>
      ),
    },
    {
      title: '类型 / 数量',
      key: 'type',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <strong>{item.typeLabel} {item.quantity} 个</strong>
          <span className="mini-note">
            {item.discrepancyType === 'SHORT'
              ? '确认后取消对应未发数量'
              : '残次品保留在残次品库存桶'}
          </span>
        </div>
      ),
    },
    {
      title: '采购行 / 来源',
      key: 'source',
      width: 200,
      render: (_, item) => (
        <div className="stack-cell">
          <span>采购行 #{item.lineNo} · <span className="mono">{item.skuCode}</span></span>
          <span className="mini-note">
            {item.discrepancyType === 'SHORT'
              ? '来源：采购对未发余量创建'
              : `批次 ${item.shipmentBatchId ?? '—'} · 来源验收 ${item.sourceAcceptanceId ?? '—'}`}
          </span>
          <span className="mini-note">创建：{item.createdBy.operatorName}（{item.createdBy.roleLabel}）· {formatDateTime(item.createdAt)}</span>
        </div>
      ),
    },
    {
      title: '单价 / 差异金额',
      key: 'amount',
      width: 190,
      render: (_, item) => (
        <div className="stack-cell">
          <strong className="mono">¥{item.amount}</strong>
          <span className="mini-note">{item.quantity} × ¥{item.unitPrice}（冻结单价，不可改）</span>
          {item.status === 'PROCESSED' ? (
            <span className="mini-note">已确认供应商待退 <strong>¥{item.refundAmount}</strong></span>
          ) : (
            <span className="mini-note">待处理，尚未形成供应商待退</span>
          )}
        </div>
      ),
    },
    {
      title: '仓库',
      key: 'warehouse',
      width: 110,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.warehouseName ?? '—'}</span>
          <span className="mini-note mono">{item.warehouseId ?? '未发无仓库'}</span>
        </div>
      ),
    },
    {
      title: '处理事实',
      key: 'processing',
      width: 220,
      render: (_, item) =>
        item.status === 'PROCESSED' ? (
          <div className="stack-cell">
            <span className="pill pill-ok">{item.processingTypeLabel ?? '退款、不补发'}</span>
            <span className="mini-note">
              {item.processedBy
                ? `${item.processedBy.operatorName}（${item.processedBy.roleLabel}）`
                : '—'}
              {' · '}
              {formatDateTime(item.processedAt)}
            </span>
            <span className="mini-note">已处理，不能撤回或重复处理</span>
          </div>
        ) : (
          <div className="stack-cell">
            <span>待处理</span>
            <span className="mini-note">只能处理为「退款、不补发」</span>
          </div>
        ),
    },
    {
      title: '操作',
      key: 'action',
      width: 190,
      render: (_, item) => {
        if (item.status === 'PROCESSED') {
          return <span className="pill pill-ok">已处理（不可撤回）</span>;
        }
        if (!canProcess) {
          return (
            <div className="stack-cell">
              <Button size="small" disabled>处理为退款、不补发</Button>
              <span className="mini-note">仅采购可处理差异</span>
            </div>
          );
        }
        return (
          <div className="stack-cell">
            <Button
              size="small"
              type="primary"
              disabled={busy !== null || order.closed}
              loading={busy === item.discrepancyId}
              aria-label={`处理差异 ${item.discrepancyId} 为退款、不补发`}
              onClick={() => void process(item)}
            >
              处理为退款、不补发
            </Button>
            <span className="mini-note">确认后不能撤回</span>
          </div>
        );
      },
    },
  ];

  return (
    <div className="po-discrepancies" aria-label="未发与破损差异处理">
      <div className="po-discrepancies-head">
        <h3 className="po-subtitle">差异处理：退款、不补发（T11）</h3>
        <span className="pill pill-amber">只退款、不补发</span>
      </div>

      <div className="po-shipment-summary" role="list" aria-label="差异汇总">
        <div role="listitem" className="po-shipment-summary-item">
          <span>未发余量</span>
          <strong>{order.shipmentSummary.unshippedRemainingQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>已取消未发</span>
          <strong>{order.quantityChain.cancelledUnshippedQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>待处理预占（PENDING SHORT）</span>
          <strong>{order.shortReservation.pendingShortQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>可创建未发差异余量（扣除预占）</span>
          <strong>{order.shortReservation.availableToCreateShortQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>待处理差异</span>
          <strong>{order.pendingDiscrepancyCount} 条</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>供应商待退</span>
          <strong>¥{order.supplierPendingRefund}</strong>
        </div>
      </div>

      {!canCreateShort && (
        <div className="readonly-notice" role="note" aria-label="差异处理角色提示">
          <LockOutlined />
          <span>
            只有采购可以创建未发（SHORT）差异，并把 SHORT 与到货破损（DAMAGED）差异处理为「退款、不补发」；
            当前角色「{roleLabel}」{readOnly ? '为只读角色' : '无权执行差异写操作'}。
            其他角色只能只读查看差异、已取消未发与供应商待退；不能创建、处理或撤回差异。
          </span>
        </div>
      )}

      <div className="po-shipment-form" role="group" aria-label="创建未发（SHORT）差异">
        <div className="po-field">
          <span className="po-field-label">采购行</span>
          <select
            className="po-select"
            aria-label="未发差异采购行"
            value={selectedLine ? String(selectedLine.lineId) : ''}
            disabled={!canOperateCreate}
            onChange={(event) => {
              setLineId(event.target.value);
              setError(null);
            }}
          >
            {order.lines.map((line) => (
              <option key={line.lineId} value={String(line.lineId)}>
                采购行 #{line.lineNo} · {line.skuCode} · 未发余量 {line.shipmentSummary.unshippedRemainingQuantity} 个
              </option>
            ))}
          </select>
        </div>
        <div className="po-field">
          <span className="po-field-label">未发差异数量（只能对未发余量创建 SHORT）</span>
          <InputNumber
            aria-label="未发差异数量"
            min={1}
            precision={0}
            value={quantity}
            disabled={!canOperateCreate}
            onChange={(value) => setQuantity(typeof value === 'number' ? value : null)}
            style={{ width: '100%' }}
          />
        </div>
        <div className="po-shipment-submit">
          <Button
            type="primary"
            disabled={!canOperateCreate || quantity === null}
            loading={busy === 'create'}
            onClick={() => void createShort()}
          >
            创建未发差异
          </Button>
          <span className="mini-note" aria-label="未发差异上限提示">
            {selectedLine
              ? `采购行 #${selectedLine.lineNo} 下单数量 ${selectedLine.orderedQuantity} 个，已声明发货 ${declaredOnLine} 个，已取消未发 ${selectedLine.quantityChain.cancelledUnshippedQuantity} 个，未发余量 ${unshippedOnLine} 个；其中待处理（PENDING）未发差异预占 ${pendingShortOnLine} 个（尚未取消，不是已取消未发），可创建未发差异余量 ${availableToCreateShortOnLine} 个；本次最多可创建 ${availableToCreateShortOnLine} 个，超量由服务端拒绝。`
              : '当前采购单没有采购行。'}
          </span>
          {stateReason && (
            <span className="mini-note" role="note" aria-label="未发差异状态提示">{stateReason}</span>
          )}
        </div>
        {error && (
          <div className="po-action-error" role="alert">
            <strong>
              {error.status === 403
                ? '差异操作因角色无权被拒绝'
                : error.status === 409
                  ? '差异操作因业务状态被拒绝'
                  : error.status === 422
                    ? '差异操作因输入数量或字段被拒绝'
                    : '差异操作被拒绝'}
              （{error.code} · HTTP {error.status}）
            </strong>
            <span>{error.message}</span>
          </div>
        )}
      </div>

      <p className="mini-note" aria-label="差异处理规则说明">
        未发（SHORT）差异只能对未发余量创建，确认后对应数量记为已取消未发；到货破损（DAMAGED）差异由验收残次自动生成，
        确认后数量仍保留在残次品库存桶。两类差异都只能处理为「退款、不补发」，金额 = 差异数量 × 采购行冻结单价；
        同一采购行待处理（PENDING）SHORT 的累计数量不能超过未发余量：可创建未发差异余量 = max(0, 未发余量 − 待处理 SHORT 预占)，
        待处理预占尚未取消、不是已取消未发，也不能再被声明发货；处理成功后预占转为已取消未发。
        确认后不能撤回或重复处理；不补发、不退货、不换货、不人工改金额；退款到账由财务在财务对账页确认（T12），
        采购单在全部关闭条件满足后自动关闭。
      </p>

      {order.discrepancyItems.length === 0 ? (
        <p className="mini-note" role="note">
          本单尚无差异事项；验收录入残次数量后自动生成待处理到货破损差异，采购可对未发余量创建未发差异。
        </p>
      ) : (
        <Table<DiscrepancyItem>
          rowKey="discrepancyId"
          size="small"
          pagination={false}
          columns={columns}
          dataSource={order.discrepancyItems}
          scroll={{ x: 1250 }}
          onRow={(item) => ({ id: `discrepancy-${item.discrepancyId}` })}
        />
      )}
    </div>
  );
}

import { useEffect, useMemo, useState } from 'react';
import { Button, InputNumber, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { LockOutlined } from '@ant-design/icons';
import { apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  PurchaseOrderDetail,
  PurchaseOrderShipmentActionResult,
  PurchaseOrderShipmentBatch,
} from '../api/types';
import { DataSourceTag } from './DataSourceTag';
import { formatDateTime } from '../utils/format';

/**
 * T7 模拟供应商分批发货：采购在明确标注“模拟”的操作区为采购行创建发货批次并指定目的仓库；
 * 展示发货批次、模拟物流、仓配余量与未发余量。所有上限由服务端校验，前端只展示服务端返回的数量。
 */
export function ShipmentBatchesPanel({
  order,
  canCreateShipment,
  operatorId,
  roleLabel,
  readOnly,
  onUpdated,
}: {
  order: PurchaseOrderDetail;
  canCreateShipment: boolean;
  operatorId: string | null;
  roleLabel: string;
  readOnly: boolean;
  onUpdated: (order: PurchaseOrderDetail, message: string) => void;
}) {
  const [lineId, setLineId] = useState<string>('');
  const [warehouseId, setWarehouseId] = useState<string>('');
  const [quantity, setQuantity] = useState<number | null>(null);
  const [logisticsNote, setLogisticsNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiRequestError | null>(null);

  const selectedLine = useMemo(
    () => order.lines.find((line) => String(line.lineId) === lineId) ?? order.lines[0] ?? null,
    [order.lines, lineId],
  );
  const selectedAllocation = useMemo(
    () => selectedLine?.allocations.find((allocation) => allocation.warehouseId === warehouseId)
      ?? selectedLine?.allocations[0]
      ?? null,
    [selectedLine, warehouseId],
  );

  useEffect(() => {
    if (!selectedLine || String(selectedLine.lineId) === lineId) {
      return;
    }
    setLineId(String(selectedLine.lineId));
    setWarehouseId(selectedLine.allocations[0]?.warehouseId ?? '');
  }, [selectedLine, lineId]);

  useEffect(() => {
    if (!selectedLine) {
      return;
    }
    if (!selectedLine.allocations.some((allocation) => allocation.warehouseId === warehouseId)) {
      setWarehouseId(selectedLine.allocations[0]?.warehouseId ?? '');
    }
  }, [selectedLine, warehouseId]);

  const pendingShortOnLine = selectedLine?.shortReservation.pendingShortQuantity ?? 0;
  const availableToShipOnLine = selectedLine?.shortReservation.availableToShipQuantity ?? 0;
  const lineBlockedByShortReservation = selectedLine !== null
    && selectedLine.shipmentSummary.unshippedRemainingQuantity > 0
    && availableToShipOnLine <= 0;
  const shipmentAllowed = order.fulfillmentBoundary.shipmentAllowed && !order.closed;
  const canOperate = canCreateShipment && shipmentAllowed && selectedLine !== null && availableToShipOnLine > 0;
  const shipLimit = selectedLine && selectedAllocation
    ? Math.min(
      selectedAllocation.shippableRemainingQuantity,
      availableToShipOnLine,
    )
    : 0;

  async function createBatch() {
    if (!operatorId || !selectedLine || !selectedAllocation || quantity === null || busy) {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const result = await apiPost<PurchaseOrderShipmentActionResult>(
        `/api/purchase-orders/${encodeURIComponent(order.purchaseOrderId)}/shipments`,
        operatorId,
        {
          lineId: selectedLine.lineId,
          warehouseId: selectedAllocation.warehouseId,
          quantity,
          ...(logisticsNote.trim() ? { logisticsNote: logisticsNote.trim() } : {}),
        },
      );
      setQuantity(null);
      setLogisticsNote('');
      onUpdated(result.purchaseOrder, result.message);
    } catch (requestError: unknown) {
      setError(asApiError(requestError));
    } finally {
      setBusy(false);
    }
  }

  const columns: ColumnsType<PurchaseOrderShipmentBatch> = [
    {
      title: '批次号',
      key: 'batch',
      width: 130,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="mono">{batch.shipmentBatchId}</span>
          <span>
            <span className="pill pill-amber">{batch.simulationLabel}</span>
          </span>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>采购行 #{batch.lineNo}</span>
          <span className="mini-note mono">{batch.skuCode}</span>
        </div>
      ),
    },
    {
      title: '目的仓库',
      key: 'warehouse',
      width: 120,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>{batch.warehouseName}</span>
          <span className="mini-note mono">{batch.warehouseId}</span>
        </div>
      ),
    },
    {
      title: '供应商声明发货量',
      key: 'declared',
      width: 140,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.supplierDeclaredQuantity} 个</strong>
          <span className="mini-note">不代表仓库实收</span>
        </div>
      ),
    },
    {
      title: '仓库实收 / 未验收',
      key: 'received',
      width: 170,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.warehouseReceivedQuantity} 个</strong>
          <span className="mini-note">
            批次剩余 {batch.remainingReceivableQuantity} 个 · 未验收 {batch.receivedNotAcceptedQuantity} 个
          </span>
          <span className="pill pill-ghost">{batch.receiptStatusLabel}</span>
        </div>
      ),
    },
    {
      title: '模拟物流信息',
      key: 'logistics',
      width: 220,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>{batch.simulatedCarrier}</span>
          <span className="mini-note mono">{batch.simulatedTrackingNo}</span>
          {batch.logisticsNote && <span className="mini-note">备注：{batch.logisticsNote}</span>}
        </div>
      ),
    },
    {
      title: '批次状态',
      key: 'status',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="pill pill-ghost">{batch.statusLabel}</span>
          <DataSourceTag kind={batch.dataSource} label={batch.dataSourceLabel} />
        </div>
      ),
    },
    {
      title: '声明时间 / 操作人',
      key: 'declaredBy',
      width: 180,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>{formatDateTime(batch.declaredAt)}</span>
          <span className="mini-note">
            {batch.declaredBy.operatorName}（{batch.declaredBy.roleLabel}）
          </span>
        </div>
      ),
    },
  ];

  return (
    <section className="panel po-shipment" aria-label="模拟供应商分批发货">
      <div className="panel-head">
        <h2 className="panel-title">
          模拟供应商分批发货
          <span className="pill pill-amber">模拟</span>
          <DataSourceTag kind="SIMULATED_PLATFORM_ACTION" label="模拟平台动作" />
        </h2>
        <span className="panel-hint">
          采购为每个采购行创建模拟供应商发货批次并指定一个已分配的仓库；发货只产生供应商声明发货与在途，
          不增加库存、已验收成本或预付款，不自动生成未发差异，也不代表真实物流
        </span>
      </div>

      {!canCreateShipment && (
        <div className="readonly-notice po-shipment-role-note" role="note" aria-label="模拟发货角色提示">
          <LockOutlined />
          <span>
            只有采购可以创建模拟供应商发货批次；当前角色「{roleLabel}」
            {readOnly ? '为只读角色' : '无权创建发货'}。
            仓库、财务、老板和店铺可以只读查看发货批次、仓配余量与数量链，不能创建发货。
          </span>
        </div>
      )}

      {canCreateShipment && !shipmentAllowed && (
        <div className="readonly-notice po-shipment-state-note" role="note" aria-label="发货状态提示">
          <LockOutlined />
          <span>
            {order.closed
              ? '采购单已关闭，不能创建模拟供应商发货批次。'
              : order.platformOrder === null
                ? '尚未模拟下单：采购单没有 1688 平台订单，未视为已支付，当前不能创建模拟发货批次。请先执行「模拟下单」与「订单拉取」。'
                : order.platformOrder.status !== 'PAID'
                  ? '模拟平台订单待拉取，尚未视为已支付，当前不能创建模拟发货批次。请先完成「订单拉取」。'
                  : order.shortReservation.pendingShortQuantity > 0
                    ? `当前未发余量 ${order.shipmentSummary.unshippedRemainingQuantity} 个中，有 ${order.shortReservation.pendingShortQuantity} 个已被待处理（PENDING）未发差异预占（尚未取消，不是已取消未发），可继续发货余量 ${order.shortReservation.availableToShipQuantity} 个，不能继续创建模拟发货批次；请先由采购处理待处理未发差异（退款、不补发）。`
                    : `当前未发余量为 ${order.shipmentSummary.unshippedRemainingQuantity} 个，不能继续创建模拟发货批次。`}
          </span>
        </div>
      )}

      {canCreateShipment && shipmentAllowed && lineBlockedByShortReservation && selectedLine && (
        <div className="readonly-notice po-shipment-state-note" role="note" aria-label="发货状态提示">
          <LockOutlined />
          <span>
            该采购行未发余量 {selectedLine.shipmentSummary.unshippedRemainingQuantity} 个已被待处理（PENDING）未发差异预占 {pendingShortOnLine} 个（尚未取消，不是已取消未发），可继续发货余量 0 个，不能创建模拟发货批次；请先由采购处理待处理未发差异（退款、不补发）。
          </span>
        </div>
      )}

      <div className="po-shipment-summary" role="list" aria-label="模拟发货汇总">
        <div role="listitem" className="po-shipment-summary-item">
          <span>供应商声明发货</span>
          <strong>{order.shipmentSummary.declaredShippedQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>在途（已声明未实收）</span>
          <strong>{order.shipmentSummary.inTransitQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>未发余量</span>
          <strong>{order.shipmentSummary.unshippedRemainingQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>待处理 SHORT 预占（PENDING，尚未取消）</span>
          <strong>{order.shortReservation.pendingShortQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>可继续发货余量（扣除待处理 SHORT 预占）</span>
          <strong>{order.shortReservation.availableToShipQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>仓库实收</span>
          <strong>{order.quantityChain.warehouseReceivedQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>未验收（已实收未验收）</span>
          <strong>{order.quantityChain.receivedNotAcceptedQuantity} 个</strong>
        </div>
        <div role="listitem" className="po-shipment-summary-item">
          <span>发货批次</span>
          <strong>{order.shipmentSummary.batchCount} 个</strong>
        </div>
      </div>

      <div className="po-shipment-form" role="group" aria-label="创建模拟发货批次">
        <div className="po-field">
          <span className="po-field-label">采购行</span>
          <select
            className="po-select"
            aria-label="发货采购行"
            value={selectedLine ? String(selectedLine.lineId) : ''}
            disabled={!canOperate || busy}
            onChange={(event) => {
              const nextLine = order.lines.find((line) => String(line.lineId) === event.target.value);
              setLineId(event.target.value);
              setWarehouseId(nextLine?.allocations[0]?.warehouseId ?? '');
              setError(null);
            }}
          >
            {order.lines.map((line) => (
              <option key={line.lineId} value={String(line.lineId)}>
                采购行 #{line.lineNo} · {line.skuCode} · {line.skuName}
              </option>
            ))}
          </select>
        </div>
        <div className="po-field">
          <span className="po-field-label">目的仓库（该采购行已分配）</span>
          <select
            className="po-select"
            aria-label="发货目的仓库"
            value={selectedAllocation?.warehouseId ?? ''}
            disabled={!canOperate || busy}
            onChange={(event) => {
              setWarehouseId(event.target.value);
              setError(null);
            }}
          >
            {selectedLine?.allocations.map((allocation) => (
              <option key={allocation.warehouseId} value={allocation.warehouseId}>
                {allocation.warehouseName}（分配 {allocation.quantity} 个，已声明 {allocation.declaredShippedQuantity} 个，仓配余量 {allocation.shippableRemainingQuantity} 个）
              </option>
            ))}
          </select>
        </div>
        <div className="po-field">
          <span className="po-field-label">供应商声明发货量（模拟）</span>
          <InputNumber
            aria-label="供应商声明发货量"
            min={1}
            precision={0}
            value={quantity}
            disabled={!canOperate || busy}
            onChange={(value) => setQuantity(typeof value === 'number' ? value : null)}
            style={{ width: '100%' }}
          />
        </div>
        <div className="po-field">
          <span className="po-field-label">模拟物流备注（可选）</span>
          <input
            className="po-shipment-note-input"
            aria-label="模拟物流备注"
            type="text"
            maxLength={200}
            value={logisticsNote}
            disabled={!canOperate || busy}
            placeholder="仅用于演示；模拟物流单号由服务端生成"
            onChange={(event) => setLogisticsNote(event.target.value)}
          />
        </div>
        <div className="po-shipment-submit">
          <Button
            type="primary"
            disabled={!canOperate || busy || !selectedLine || !selectedAllocation || quantity === null}
            loading={busy}
            onClick={() => void createBatch()}
          >
            创建模拟发货批次
          </Button>
          <span className="mini-note" aria-label="本次发货上限提示">
            {canOperate && selectedLine && selectedAllocation
              ? `当前可选 ${selectedAllocation.warehouseName}：该仓仓配余量 ${selectedAllocation.shippableRemainingQuantity} 个，本采购行未发余量 ${selectedLine.shipmentSummary.unshippedRemainingQuantity} 个，其中待处理（PENDING）未发差异预占 ${pendingShortOnLine} 个（尚未取消，不是已取消未发），可继续发货余量 ${availableToShipOnLine} 个，本次最多可发 ${shipLimit} 个；超量请求由服务端拒绝。`
              : '只有已完成订单拉取（模拟视为已支付）的采购单可由采购创建模拟发货批次。'}
          </span>
        </div>
        {error && (
          <div className="po-action-error" role="alert">
            <strong>模拟发货被拒绝（{error.code}）</strong>
            <span>{error.message}</span>
          </div>
        )}
      </div>

      <div className="po-shipment-batches" aria-label="模拟发货批次列表">
        {order.shipmentBatches.length === 0 ? (
          <p className="mini-note" role="note">
            尚未创建模拟发货批次：仅已完成订单拉取（模拟平台订单视为已支付）的采购单可由采购创建；
            未支付或已关闭的采购单会被服务端拒绝发货。
          </p>
        ) : (
          <Table<PurchaseOrderShipmentBatch>
            rowKey="shipmentBatchId"
            size="small"
            pagination={false}
            columns={columns}
            dataSource={order.shipmentBatches}
            scroll={{ x: 1120 }}
            onRow={(batch) => ({ id: `batch-${batch.shipmentBatchId}` })}
          />
        )}
      </div>

      <ul className="po-order-notes">
        <li>{order.shipmentSummary.note}</li>
        {order.shipmentBatches.map((batch) => (
          <li key={batch.shipmentBatchId}>{batch.note}</li>
        ))}
      </ul>
    </section>
  );
}

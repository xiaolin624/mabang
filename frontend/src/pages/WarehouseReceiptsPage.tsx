import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, InputNumber, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  InboxOutlined,
  LockOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { apiGet, apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  GoodsReceipt,
  WarehouseContext,
  WarehouseContextList,
  WarehouseReceiptActionResult,
  WarehouseReceiptBatch,
  WarehouseReceiptWorklist,
} from '../api/types';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

const CONTEXT_STORAGE_KEY = 'mabang.warehouseContextId';

/**
 * T8 仓库作业页：按当前仓库上下文只展示发往该仓的待收货批次与实收记录。
 * 只有仓库角色可以确认实收；所有批次剩余、采购行可收余量、未验收与禁用原因由服务端数据驱动。
 * 实收只记录「已实收未验收」，不增加可卖库存或已验收成本，店铺仍可能断货。
 */
export default function WarehouseReceiptsPage() {
  const { me, operatorId } = useOperator();
  const [contexts, setContexts] = useState<WarehouseContext[]>([]);
  const [contextsError, setContextsError] = useState<ApiRequestError | null>(null);
  const [warehouseId, setWarehouseId] = useState<string | null>(null);
  const [worklist, setWorklist] = useState<WarehouseReceiptWorklist | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);
  const [selectedBatchId, setSelectedBatchId] = useState<string>('');
  const [quantity, setQuantity] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const [actionError, setActionError] = useState<ApiRequestError | null>(null);

  const canConfirm = me?.permissions.includes('CONFIRM_WAREHOUSE_RECEIPT') === true;

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setContextsError(null);
    apiGet<WarehouseContextList>('/api/warehouse/warehouses', operatorId)
      .then((result) => {
        if (cancelled) {
          return;
        }
        setContexts(result.items);
        setWarehouseId((current) => {
          if (current) {
            return current;
          }
          let stored: string | null = null;
          try {
            stored = window.localStorage.getItem(CONTEXT_STORAGE_KEY);
          } catch {
            stored = null;
          }
          const initial = result.items.find((item) => item.warehouseId === stored) ?? result.items[0];
          return initial?.warehouseId ?? null;
        });
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setContextsError(asApiError(requestError));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, reloadTick]);

  useEffect(() => {
    if (!operatorId || !warehouseId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<WarehouseReceiptWorklist>('/api/warehouse/receipt-batches', operatorId, { warehouseId })
      .then((result) => {
        if (!cancelled) {
          setWorklist(result);
        }
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setError(asApiError(requestError));
          setWorklist(null);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, warehouseId, reloadTick]);

  useEffect(() => {
    setQuantity(null);
    setActionMessage(null);
    setActionError(null);
    setSelectedBatchId('');
  }, [operatorId]);

  const pendingBatches = useMemo(
    () => (worklist?.batches ?? []).filter(
      (batch) => batch.remainingReceivableQuantity > 0 && !batch.purchaseOrderClosed,
    ),
    [worklist],
  );
  const receivedBatches = useMemo(
    () => (worklist?.batches ?? []).filter((batch) => batch.warehouseReceivedQuantity > 0),
    [worklist],
  );
  const selectedBatch = useMemo(
    () => pendingBatches.find((batch) => batch.shipmentBatchId === selectedBatchId)
      ?? pendingBatches[0]
      ?? null,
    [pendingBatches, selectedBatchId],
  );

  useEffect(() => {
    if (selectedBatch && selectedBatch.shipmentBatchId !== selectedBatchId) {
      setSelectedBatchId(selectedBatch.shipmentBatchId);
    }
  }, [selectedBatch, selectedBatchId]);

  function selectContext(nextWarehouseId: string) {
    if (nextWarehouseId === warehouseId) {
      return;
    }
    setWarehouseId(nextWarehouseId);
    setWorklist(null);
    setError(null);
    setSelectedBatchId('');
    setQuantity(null);
    setActionMessage(null);
    setActionError(null);
    try {
      window.localStorage.setItem(CONTEXT_STORAGE_KEY, nextWarehouseId);
    } catch {
      // localStorage 不可用时仍可在当前页面切换仓库上下文。
    }
  }

  async function confirmReceipt() {
    if (!operatorId || !worklist || !selectedBatch || quantity === null || busy) {
      return;
    }
    setBusy(true);
    setActionError(null);
    setActionMessage(null);
    try {
      const result = await apiPost<WarehouseReceiptActionResult>(
        `/api/warehouse/receipt-batches/${encodeURIComponent(selectedBatch.shipmentBatchId)}/receipts`,
        operatorId,
        {
          warehouseId: worklist.warehouseId,
          quantity,
        },
      );
      setWorklist(result.worklist);
      setActionMessage(result.message);
      setQuantity(null);
      setSelectedBatchId(result.shipmentBatch.remainingReceivableQuantity > 0
        ? result.shipmentBatch.shipmentBatchId
        : '');
    } catch (requestError: unknown) {
      setActionError(asApiError(requestError));
    } finally {
      setBusy(false);
    }
  }

  const pendingColumns: ColumnsType<WarehouseReceiptBatch> = [
    {
      title: '批次号',
      key: 'batch',
      width: 150,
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
      title: '采购单 / 采购行 / 内部 SKU',
      key: 'order',
      width: 190,
      render: (_, batch) => (
        <div className="stack-cell">
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(batch.purchaseOrderId)}`}>
            {batch.purchaseOrderId}
          </Link>
          <span>采购行 #{batch.lineNo}</span>
          <span className="mini-note mono">{batch.skuCode}</span>
        </div>
      ),
    },
    {
      title: '来源标识（T7 模拟发货）',
      key: 'source',
      width: 230,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>{batch.simulatedCarrier}</span>
          <span className="mini-note mono">{batch.simulatedTrackingNo}</span>
          <span className="mini-note">模拟物流 · 不代表真实物流</span>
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
      title: '本批已实收 / 剩余待收',
      key: 'received',
      width: 160,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.warehouseReceivedQuantity} 个 / {batch.remainingReceivableQuantity} 个</strong>
          <span className="mini-note">已实收未验收 {batch.receivedNotAcceptedQuantity} 个</span>
        </div>
      ),
    },
    {
      title: '采购行可收余量',
      key: 'lineRemaining',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.lineReceivableRemainingQuantity} 个</strong>
          <span className="mini-note">
            下单 {batch.orderedQuantity} · 行累计实收 {batch.lineReceivedQuantity}
          </span>
        </div>
      ),
    },
    {
      title: '实收状态',
      key: 'status',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="pill pill-ghost">{batch.receiptStatusLabel}</span>
          <DataSourceTag kind={batch.dataSource} label={batch.dataSourceLabel} />
        </div>
      ),
    },
  ];

  const receivedColumns: ColumnsType<WarehouseReceiptBatch> = [
    {
      title: '批次号',
      key: 'batch',
      width: 130,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="mono">{batch.shipmentBatchId}</span>
          <span className="mini-note">{batch.simulationLabel}模拟发货</span>
        </div>
      ),
    },
    {
      title: '采购单 / 采购行 / 内部 SKU',
      key: 'order',
      width: 170,
      render: (_, batch) => (
        <div className="stack-cell">
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(batch.purchaseOrderId)}`}>
            {batch.purchaseOrderId}
          </Link>
          <span>采购行 #{batch.lineNo}</span>
          <span className="mini-note mono">{batch.skuCode}</span>
        </div>
      ),
    },
    {
      title: '仓库',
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
      width: 130,
      render: (_, batch) => <strong>{batch.supplierDeclaredQuantity} 个</strong>,
    },
    {
      title: '仓库实收 / 未验收',
      key: 'received',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.warehouseReceivedQuantity} 个</strong>
          <span className="mini-note">未验收 {batch.receivedNotAcceptedQuantity} 个</span>
        </div>
      ),
    },
    {
      title: '验收合格 / 上架可卖 / 残次',
      key: 'notAccepted',
      width: 160,
      render: () => (
        <div className="stack-cell">
          <strong>
            {worklist?.acceptedQualifiedQuantity ?? 0} 个 / {worklist?.listedSellableQuantity ?? 0} 个 /{' '}
            {worklist?.defectiveQuantity ?? 0} 个
          </strong>
          <span className="mini-note">T8 只记录实收；验收由 T9 交付</span>
        </div>
      ),
    },
    {
      title: '实收状态',
      key: 'status',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="pill pill-ghost">{batch.receiptStatusLabel}</span>
          <span className="mini-note">未验收 ≠ 可卖或已验收成本</span>
        </div>
      ),
    },
  ];

  const receiptColumns: ColumnsType<GoodsReceipt> = [
    {
      title: '实收单号',
      key: 'receipt',
      width: 130,
      render: (_, receipt) => (
        <div className="stack-cell">
          <span className="mono">{receipt.receiptId}</span>
          <span className="pill pill-ghost">{receipt.statusLabel}</span>
        </div>
      ),
    },
    {
      title: '批次号 / 采购单',
      key: 'batch',
      width: 170,
      render: (_, receipt) => (
        <div className="stack-cell">
          <span className="mono">{receipt.shipmentBatchId}</span>
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(receipt.purchaseOrderId)}`}>
            {receipt.purchaseOrderId}
          </Link>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 150,
      render: (_, receipt) => (
        <div className="stack-cell">
          <span>采购行 #{receipt.lineNo}</span>
          <span className="mini-note mono">{receipt.skuCode}</span>
        </div>
      ),
    },
    {
      title: '经办仓库',
      key: 'warehouse',
      width: 120,
      render: (_, receipt) => (
        <div className="stack-cell">
          <span>{receipt.warehouseName}</span>
          <span className="mini-note mono">{receipt.warehouseId}</span>
        </div>
      ),
    },
    {
      title: '本次实收数量',
      key: 'quantity',
      width: 120,
      render: (_, receipt) => (
        <div className="stack-cell">
          <strong>{receipt.receivedQuantity} 个</strong>
          <span className="mini-note">未验收</span>
        </div>
      ),
    },
    {
      title: '操作人 / 时间',
      key: 'operator',
      width: 190,
      render: (_, receipt) => (
        <div className="stack-cell">
          <span>{receipt.receivedBy.operatorName}（{receipt.receivedBy.roleLabel}）</span>
          <span className="mini-note">{formatDateTime(receipt.receivedAt)}</span>
        </div>
      ),
    },
    {
      title: '来源',
      key: 'source',
      width: 150,
      render: (_, receipt) => (
        <DataSourceTag kind={receipt.dataSource} label={receipt.dataSourceLabel} />
      ),
    },
  ];

  const currentContext = contexts.find((item) => item.warehouseId === warehouseId) ?? null;
  const limit = selectedBatch
    ? Math.min(selectedBatch.remainingReceivableQuantity, selectedBatch.lineReceivableRemainingQuantity)
    : 0;
  const confirmDisabled = !canConfirm || busy || !selectedBatch || quantity === null || quantity < 1;

  return (
    <div className="page warehouse-page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">仓库作业 · 仓库上下文 · 本仓待收货批次 · 已实收未验收</div>
          <h1 className="page-title">仓库作业</h1>
          <p className="page-subtitle">
            当前仓库上下文只展示发往该仓的待收货批次。仓库确认实收受批次剩余量（供应商声明发货减本批已实收）与采购行可收余量
            （下单量减累计实收减已取消未发）双重限制；允许在剩余量内分批实收，剩余未收继续留在在途。
            收货只记录已实收未验收，不增加可卖库存或已验收成本；验收由 T9 交付。
          </p>
          <div className="page-crumbs">
            <Link to="/purchase-orders">查看采购单列表</Link>
          </div>
        </div>
        <div className="page-actions">
          <Button icon={<ReloadOutlined />} onClick={() => setReloadTick((tick) => tick + 1)}>
            刷新仓库作业
          </Button>
        </div>
      </div>

      {contextsError && (
        <ErrorBlock error={contextsError} onRetry={() => setReloadTick((tick) => tick + 1)} />
      )}

      <section className="panel warehouse-context-panel" aria-label="仓库上下文">
        <div className="panel-head">
          <h2 className="panel-title">
            <InboxOutlined /> 当前仓库上下文
            <span className="pill pill-ghost">不新增角色 · 两个仓库分别作业</span>
          </h2>
          <span className="panel-hint">
            同一仓库操作人通过上下文切换深圳仓 / 义乌仓；每个上下文页面与接口只返回发往所选仓库的批次，
            服务端同时校验确认实收动作只针对所选仓库
          </span>
        </div>
        <div className="warehouse-context-switch" role="group" aria-label="当前仓库上下文切换">
          {contexts.map((context) => (
            <button
              key={context.warehouseId}
              type="button"
              className={`warehouse-context-button ${warehouseId === context.warehouseId ? 'active' : ''}`}
              aria-pressed={warehouseId === context.warehouseId}
              aria-label={`切换到${context.warehouseName}上下文`}
              disabled={busy}
              onClick={() => selectContext(context.warehouseId)}
            >
              <strong>{context.warehouseName}</strong>
              <span className="mono">{context.warehouseId}</span>
            </button>
          ))}
        </div>
        <p className="warehouse-context-current" aria-label="当前仓库上下文">
          当前仓库上下文：<strong>{currentContext?.warehouseName ?? worklist?.warehouseName ?? '—'}</strong>
          <span className="mono">
            （{currentContext?.warehouseId ?? worklist?.warehouseId ?? '—'}）
          </span>
          仅显示发往该仓的待收批次与实收记录。
        </p>
      </section>

      {!canConfirm && me && (
        <div className="readonly-notice warehouse-role-note" role="note" aria-label="仓库实收角色提示">
          <LockOutlined />
          <span>
            只有仓库角色可以确认实收；当前角色「{me.roleLabel}」
            {me.readOnly ? '为只读角色' : '无权确认实收'}。
            老板与店铺只读，采购与财务不能代替收货，只能只读查看本仓待收批次与实收记录。
          </span>
        </div>
      )}

      {actionMessage && (
        <div className="po-success" role="status">
          {actionMessage}
        </div>
      )}

      {error && !worklist && (
        <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
      )}
      {!worklist && !error && <LoadingBlock text="正在读取当前仓库上下文的待收货批次与实收记录…" />}

      {worklist && (
        <>
          <div className="po-shipment-summary warehouse-summary" role="list" aria-label="本仓实收汇总">
            <div role="listitem" className="po-shipment-summary-item">
              <span>待收批次</span>
              <strong>{worklist.pendingBatchCount} 个</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>待收数量</span>
              <strong>{worklist.pendingReceivableQuantity} 个</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>已实收未验收</span>
              <strong>{worklist.receivedNotAcceptedQuantity} 个</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>验收合格</span>
              <strong>{worklist.acceptedQualifiedQuantity} 个</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>上架可卖库存</span>
              <strong>{worklist.listedSellableQuantity} 个</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>残次品</span>
              <strong>{worklist.defectiveQuantity} 个</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>已验收成本</span>
              <strong>¥{worklist.acceptedCost}</strong>
            </div>
            <div role="listitem" className="po-shipment-summary-item">
              <span>实收记录</span>
              <strong>{worklist.receiptCount} 条</strong>
            </div>
          </div>

          <section className="panel warehouse-receipt-pending" aria-label="本仓待收货批次">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓待收货批次（{worklist.warehouseName}）
                <span className="pill pill-amber">仅当前仓库上下文</span>
                <DataSourceTag kind="SIMULATED_PLATFORM_ACTION" label="模拟发货来源" />
              </h2>
              <span className="panel-hint">
                批次与模拟物流来自 T7 的模拟供应商发货声明，不代表真实物流；实收由仓库在当前上下文按批次确认，
                超收由服务端 409 拒绝且不产生库存、成本、预付款或退款
              </span>
            </div>

            {!canConfirm && (
              <div className="readonly-notice warehouse-pending-role-note" role="note" aria-label="待收批次只读提示">
                <LockOutlined />
                <span>
                  当前角色「{me?.roleLabel ?? ''}」只读查看本仓待收货批次；只有仓库角色可以确认实收。
                </span>
              </div>
            )}

            {canConfirm && pendingBatches.length === 0 && (
              <div className="readonly-notice warehouse-state-note" role="note" aria-label="仓库实收状态提示">
                <LockOutlined />
                <span>
                  {worklist.warehouseName}当前没有待收货批次：可能尚未由采购创建发往该仓的模拟发货批次，
                  或该仓批次已全部实收。剩余未收数量为 0 时服务端拒绝继续实收。
                </span>
              </div>
            )}

            {pendingBatches.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无待收货批次；已实收但未验收的批次见下方「本仓实收未验收」。
              </p>
            ) : (
              <Table<WarehouseReceiptBatch>
                rowKey="shipmentBatchId"
                size="small"
                pagination={false}
                columns={pendingColumns}
                dataSource={pendingBatches}
                scroll={{ x: 1150 }}
              />
            )}

            <div className="po-shipment-form warehouse-receipt-form" role="group" aria-label="确认仓库实收">
              <div className="po-field">
                <span className="po-field-label">待收批次（仅 {worklist.warehouseName}）</span>
                <select
                  className="po-select"
                  aria-label="待收批次"
                  value={selectedBatch?.shipmentBatchId ?? ''}
                  disabled={!canConfirm || busy || pendingBatches.length === 0}
                  onChange={(event) => {
                    setSelectedBatchId(event.target.value);
                    setQuantity(null);
                    setActionError(null);
                    setActionMessage(null);
                  }}
                >
                  {pendingBatches.length === 0 && <option value="">当前仓库暂无待收批次</option>}
                  {pendingBatches.map((batch) => (
                    <option key={batch.shipmentBatchId} value={batch.shipmentBatchId}>
                      {batch.shipmentBatchId} · {batch.purchaseOrderId} 采购行 #{batch.lineNo} · {batch.skuCode} ·
                      批次剩余 {batch.remainingReceivableQuantity} 个 · 采购行可收余量{' '}
                      {batch.lineReceivableRemainingQuantity} 个
                    </option>
                  ))}
                </select>
              </div>
              <div className="po-field">
                <span className="po-field-label">本次实收数量（正整数，未验收）</span>
                <InputNumber
                  aria-label="本次实收数量"
                  min={1}
                  precision={0}
                  value={quantity}
                  disabled={!canConfirm || busy || !selectedBatch}
                  onChange={(value) => setQuantity(typeof value === 'number' ? value : null)}
                  style={{ width: '100%' }}
                />
              </div>
              <div className="po-shipment-submit">
                <Button
                  type="primary"
                  disabled={confirmDisabled}
                  loading={busy}
                  onClick={() => void confirmReceipt()}
                >
                  确认实收
                </Button>
                <span className="mini-note" aria-label="本次实收上限提示">
                  {!canConfirm
                    ? '只有仓库角色可以在当前仓库上下文确认实收；老板、店铺只读，采购与财务不能代替收货。'
                    : !selectedBatch
                      ? '当前仓库没有可实收的待收批次；请先由采购创建发往本仓的模拟发货批次。'
                      : `当前批次 ${selectedBatch.shipmentBatchId} 剩余待收 ${selectedBatch.remainingReceivableQuantity} 个，`
                        + `采购行可收余量 ${selectedBatch.lineReceivableRemainingQuantity} 个，本次最多可收 ${limit} 个；`
                        + '可在剩余量内分批实收，超量请求由服务端 409 拒绝且无副作用。'}
                </span>
              </div>
            </div>

            {actionError && (
              <div className="po-action-error warehouse-action-error" role="alert">
                <strong>仓库实收被拒绝（{actionError.code} · HTTP {actionError.status}）</strong>
                <span>{actionError.message}</span>
              </div>
            )}
          </section>

          <section className="panel warehouse-receipt-not-accepted" aria-label="本仓实收未验收">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓实收未验收（{worklist.warehouseName}）
                <span className="pill pill-ghost">已实收未验收</span>
              </h2>
              <span className="panel-hint">
                未验收数量等于本仓累计实收；验收合格、上架可卖、残次与已验收成本在 T8 仍为 0，
                验收由 T9 交付、上架由 T10 交付
              </span>
            </div>
            {receivedBatches.length === 0 ? (
              <p className="mini-note" role="note">
                {worklist.warehouseName}尚未发生仓库实收：确认实收后会在此显示已实收未验收批次与数量。
              </p>
            ) : (
              <Table<WarehouseReceiptBatch>
                rowKey="shipmentBatchId"
                size="small"
                pagination={false}
                columns={receivedColumns}
                dataSource={receivedBatches}
                scroll={{ x: 1050 }}
              />
            )}
          </section>

          <section className="panel warehouse-receipt-records" aria-label="本仓实收记录">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓实收记录
                <span className="count-chip">{worklist.receiptCount} 条</span>
                <DataSourceTag kind="WAREHOUSE_ACTION" label="仓库实收（未验收）" />
              </h2>
              <span className="panel-hint">
                每笔实收记录仓库、批次、数量、操作人与时间；实收只写入已实收未验收事实与审计，不写库存、成本、预付款或退款
              </span>
            </div>
            {worklist.receipts.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无实收记录；仓库确认实收后按时间顺序列出。
              </p>
            ) : (
              <Table<GoodsReceipt>
                rowKey="receiptId"
                size="small"
                pagination={false}
                columns={receiptColumns}
                dataSource={worklist.receipts}
                scroll={{ x: 1050 }}
              />
            )}
          </section>

          <section className="panel po-scope-note warehouse-scope-note" aria-label="仓库实收口径与边界说明">
            <h2 className="panel-title">口径与边界</h2>
            <ul className="po-order-notes">
              {Object.entries(worklist.notes).map(([key, value]) => (
                <li key={key}>{value}</li>
              ))}
            </ul>
          </section>
        </>
      )}
    </div>
  );
}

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
  DiscrepancyItem,
  GoodsReceipt,
  InventoryBucket,
  InventoryMovement,
  WarehouseAcceptance,
  WarehouseAcceptanceActionResult,
  WarehouseContext,
  WarehouseContextList,
  WarehouseListing,
  WarehouseListingActionResult,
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
 * T8/T9/T10 仓库作业页：按当前仓库上下文只展示发往该仓的待收货批次、实收记录、验收记录与上架记录。
 * 只有仓库角色可以确认实收、录入验收与上架；所有数量、库存桶、已验收成本与禁用原因由服务端数据驱动。
 * 实收只记录「已实收未验收」；验收把未验收量拆成验收合格（待上架）与残次品（并生成待处理破损差异）；
 * 上架在同一仓库把验收合格待上架转为可卖库存，首次恢复写入店铺库存恢复事件；上架不改变残次品、已验收成本或预付款。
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
  const [selectedAcceptanceBatchId, setSelectedAcceptanceBatchId] = useState<string>('');
  const [qualifiedQuantity, setQualifiedQuantity] = useState<number | null>(null);
  const [defectiveQuantity, setDefectiveQuantity] = useState<number | null>(null);
  const [acceptanceBusy, setAcceptanceBusy] = useState(false);
  const [acceptanceMessage, setAcceptanceMessage] = useState<string | null>(null);
  const [acceptanceError, setAcceptanceError] = useState<ApiRequestError | null>(null);
  const [selectedListingBatchId, setSelectedListingBatchId] = useState<string>('');
  const [listingQuantity, setListingQuantity] = useState<number | null>(null);
  const [listingBusy, setListingBusy] = useState(false);
  const [listingMessage, setListingMessage] = useState<string | null>(null);
  const [listingError, setListingError] = useState<ApiRequestError | null>(null);

  const canConfirm = me?.permissions.includes('CONFIRM_WAREHOUSE_RECEIPT') === true;
  const canAccept = me?.permissions.includes('CONFIRM_WAREHOUSE_ACCEPTANCE') === true;
  const canList = me?.permissions.includes('CONFIRM_WAREHOUSE_LISTING') === true;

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
    setAcceptanceMessage(null);
    setAcceptanceError(null);
    setListingMessage(null);
    setListingError(null);
    setSelectedBatchId('');
    setSelectedAcceptanceBatchId('');
    setSelectedListingBatchId('');
    setQualifiedQuantity(null);
    setDefectiveQuantity(null);
    setListingQuantity(null);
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
  const pendingAcceptanceBatches = useMemo(
    () => (worklist?.batches ?? []).filter(
      (batch) => batch.pendingAcceptanceQuantity > 0 && !batch.purchaseOrderClosed,
    ),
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

  const selectedAcceptanceBatch = useMemo(
    () => pendingAcceptanceBatches.find((batch) => batch.shipmentBatchId === selectedAcceptanceBatchId)
      ?? pendingAcceptanceBatches[0]
      ?? null,
    [pendingAcceptanceBatches, selectedAcceptanceBatchId],
  );

  useEffect(() => {
    if (selectedAcceptanceBatch
      && selectedAcceptanceBatch.shipmentBatchId !== selectedAcceptanceBatchId) {
      setSelectedAcceptanceBatchId(selectedAcceptanceBatch.shipmentBatchId);
    }
  }, [selectedAcceptanceBatch, selectedAcceptanceBatchId]);

  const pendingListingBatches = useMemo(
    () => (worklist?.batches ?? []).filter(
      (batch) => batch.pendingListingQuantity > 0 && !batch.purchaseOrderClosed,
    ),
    [worklist],
  );

  const selectedListingBatch = useMemo(
    () => pendingListingBatches.find((batch) => batch.shipmentBatchId === selectedListingBatchId)
      ?? pendingListingBatches[0]
      ?? null,
    [pendingListingBatches, selectedListingBatchId],
  );

  useEffect(() => {
    if (selectedListingBatch
      && selectedListingBatch.shipmentBatchId !== selectedListingBatchId) {
      setSelectedListingBatchId(selectedListingBatch.shipmentBatchId);
    }
  }, [selectedListingBatch, selectedListingBatchId]);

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
    setSelectedAcceptanceBatchId('');
    setQualifiedQuantity(null);
    setDefectiveQuantity(null);
    setAcceptanceMessage(null);
    setAcceptanceError(null);
    setSelectedListingBatchId('');
    setListingQuantity(null);
    setListingMessage(null);
    setListingError(null);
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

  async function recordAcceptance() {
    if (!operatorId || !worklist || !selectedAcceptanceBatch || acceptanceBusy) {
      return;
    }
    setAcceptanceBusy(true);
    setAcceptanceError(null);
    setAcceptanceMessage(null);
    try {
      const result = await apiPost<WarehouseAcceptanceActionResult>(
        `/api/warehouse/receipt-batches/${encodeURIComponent(selectedAcceptanceBatch.shipmentBatchId)}/acceptances`,
        operatorId,
        {
          warehouseId: worklist.warehouseId,
          qualifiedQuantity: qualifiedQuantity ?? 0,
          defectiveQuantity: defectiveQuantity ?? 0,
        },
      );
      setWorklist(result.worklist);
      setAcceptanceMessage(result.message);
      setQualifiedQuantity(null);
      setDefectiveQuantity(null);
      setSelectedAcceptanceBatchId(result.shipmentBatch.pendingAcceptanceQuantity > 0
        ? result.shipmentBatch.shipmentBatchId
        : '');
    } catch (requestError: unknown) {
      setAcceptanceError(asApiError(requestError));
    } finally {
      setAcceptanceBusy(false);
    }
  }

  async function recordListing() {
    if (!operatorId || !worklist || !selectedListingBatch || listingQuantity === null || listingBusy) {
      return;
    }
    setListingBusy(true);
    setListingError(null);
    setListingMessage(null);
    try {
      const result = await apiPost<WarehouseListingActionResult>(
        `/api/warehouse/receipt-batches/${encodeURIComponent(selectedListingBatch.shipmentBatchId)}/listings`,
        operatorId,
        {
          warehouseId: worklist.warehouseId,
          quantity: listingQuantity,
        },
      );
      setWorklist(result.worklist);
      setListingMessage(result.message);
      setListingQuantity(null);
      setSelectedListingBatchId(result.shipmentBatch.pendingListingQuantity > 0
        ? result.shipmentBatch.shipmentBatchId
        : '');
    } catch (requestError: unknown) {
      setListingError(asApiError(requestError));
    } finally {
      setListingBusy(false);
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
          <span className="mini-note">验收合格进入待上架库存桶；上架后待上架转为同仓可卖库存</span>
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

  const pendingAcceptanceColumns: ColumnsType<WarehouseReceiptBatch> = [
    {
      title: '批次号',
      key: 'batch',
      width: 130,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="mono">{batch.shipmentBatchId}</span>
          <span className="pill pill-ghost">{batch.simulationLabel}发货</span>
        </div>
      ),
    },
    {
      title: '采购单 / 采购行 / 内部 SKU',
      key: 'order',
      width: 180,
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
      width: 110,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>{batch.warehouseName}</span>
          <span className="mini-note mono">{batch.warehouseId}</span>
        </div>
      ),
    },
    {
      title: '仓库实收',
      key: 'received',
      width: 100,
      render: (_, batch) => <strong>{batch.warehouseReceivedQuantity} 个</strong>,
    },
    {
      title: '已验收（合格 / 残次）',
      key: 'accepted',
      width: 160,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.acceptanceStatusLabel}</strong>
          <span className="mini-note">
            合格 {batch.acceptedQualifiedQuantity} 个 · 残次 {batch.defectiveQuantity} 个
          </span>
        </div>
      ),
    },
    {
      title: '待验收',
      key: 'pending',
      width: 110,
      render: (_, batch) => (
        <div className="stack-cell">
          <strong>{batch.pendingAcceptanceQuantity} 个</strong>
          <span className="mini-note">未验收</span>
        </div>
      ),
    },
  ];

  const acceptanceRecordColumns: ColumnsType<WarehouseAcceptance> = [
    {
      title: '验收单号',
      key: 'acceptance',
      width: 130,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.acceptanceId}</span>
          <span className="pill pill-ok">{item.statusLabel}</span>
        </div>
      ),
    },
    {
      title: '批次 / 采购单',
      key: 'batch',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.shipmentBatchId}</span>
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}>
            {item.purchaseOrderId}
          </Link>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 140,
      render: (_, item) => (
        <div className="stack-cell">
          <span>采购行 #{item.lineNo}</span>
          <span className="mini-note mono">{item.skuCode}</span>
        </div>
      ),
    },
    {
      title: '仓库',
      key: 'warehouse',
      width: 110,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.warehouseName}</span>
          <span className="mini-note mono">{item.warehouseId}</span>
        </div>
      ),
    },
    {
      title: '本次验收（合格 / 残次）',
      key: 'quantity',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <strong>合格 {item.acceptedQualifiedQuantity} 个 · 残次 {item.defectiveQuantity} 个</strong>
          <span className="mini-note">合计 {item.acceptedQuantity} 个</span>
        </div>
      ),
    },
    {
      title: '操作人 / 时间',
      key: 'operator',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.acceptedBy.operatorName}（{item.acceptedBy.roleLabel}）</span>
          <span className="mini-note">{formatDateTime(item.acceptedAt)}</span>
        </div>
      ),
    },
    {
      title: '来源',
      key: 'source',
      width: 160,
      render: (_, item) => (
        <DataSourceTag kind={item.dataSource} label={item.dataSourceLabel} />
      ),
    },
  ];

  const discrepancyColumns: ColumnsType<DiscrepancyItem> = [
    {
      title: '差异编号',
      key: 'discrepancy',
      width: 130,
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
      width: 140,
      render: (_, item) => (
        <div className="stack-cell">
          <strong>{item.typeLabel} {item.quantity} 个</strong>
          <span className="mini-note">残次品保留在残次品库存桶</span>
        </div>
      ),
    },
    {
      title: '批次 / 来源验收',
      key: 'source',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.shipmentBatchId ?? '—'}</span>
          <span className="mini-note">来源验收 {item.sourceAcceptanceId ?? '—'}</span>
        </div>
      ),
    },
    {
      title: '单价 / 差异金额',
      key: 'amount',
      width: 160,
      render: (_, item) => (
        <div className="stack-cell">
          <strong className="mono">¥{item.amount}</strong>
          <span className="mini-note">
            {item.quantity} × ¥{item.unitPrice}
            {item.status === 'PROCESSED'
              ? `（已处理为退款、不补发，供应商待退 ¥${item.refundAmount}）`
              : '（待采购处理为退款、不补发）'}
          </span>
        </div>
      ),
    },
    {
      title: '采购单 / 内部 SKU',
      key: 'order',
      width: 160,
      render: (_, item) => (
        <div className="stack-cell">
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}>
            {item.purchaseOrderId}
          </Link>
          <span className="mini-note mono">{item.skuCode}</span>
        </div>
      ),
    },
    {
      title: '创建人 / 时间',
      key: 'created',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.createdBy.operatorName}（{item.createdBy.roleLabel}）</span>
          <span className="mini-note">{formatDateTime(item.createdAt)}</span>
        </div>
      ),
    },
  ];

  const inventoryBucketColumns: ColumnsType<InventoryBucket> = [
    {
      title: '内部 SKU',
      key: 'sku',
      width: 200,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.skuCode}</span>
          <span className="mini-note">{item.skuName}</span>
        </div>
      ),
    },
    {
      title: '验收合格待上架',
      key: 'pendingListing',
      width: 140,
      render: (_, item) => <strong>{item.pendingListingQuantity} 个</strong>,
    },
    {
      title: '可卖库存（SELLABLE）',
      key: 'sellable',
      width: 140,
      render: (_, item) => <strong>{item.sellableQuantity} 个</strong>,
    },
    {
      title: '残次品（DEFECTIVE）',
      key: 'defective',
      width: 140,
      render: (_, item) => <strong>{item.defectiveQuantity} 个</strong>,
    },
    {
      title: '仓库 / 来源',
      key: 'warehouse',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.warehouseName}（{item.warehouseId}）</span>
          <DataSourceTag kind={item.dataSource} label={item.dataSourceLabel} />
        </div>
      ),
    },
  ];

  const movementColumns: ColumnsType<InventoryMovement> = [
    {
      title: '流水号',
      key: 'movement',
      width: 100,
      render: (_, item) => <span className="mono">#{item.movementId}</span>,
    },
    {
      title: '库存桶 / 数量变化',
      key: 'bucket',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <strong>{item.bucketLabel} {item.quantityDelta > 0 ? '+' : ''}{item.quantityDelta} 个</strong>
          <span className="mini-note mono">{item.bucketCode}</span>
        </div>
      ),
    },
    {
      title: '原因 / 关联验收',
      key: 'reason',
      width: 210,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.reasonLabel}</span>
          <span className="mini-note">关联 {item.relatedObjectId} · {item.reasonCode}</span>
        </div>
      ),
    },
    {
      title: '内部 SKU / 仓库',
      key: 'sku',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.skuCode}</span>
          <span className="mini-note">{item.warehouseId}</span>
        </div>
      ),
    },
    {
      title: '时间 / 操作人',
      key: 'time',
      width: 190,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{formatDateTime(item.occurredAt)}</span>
          <span className="mini-note">{item.operatorName ?? item.operatorId ?? '系统'} · {item.source}</span>
        </div>
      ),
    },
  ];

  const listingBatchColumns: ColumnsType<WarehouseReceiptBatch> = [
    {
      title: '批次号',
      key: 'batch',
      width: 150,
      render: (_, batch) => (
        <div className="stack-cell">
          <span className="mono">{batch.shipmentBatchId}</span>
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(batch.purchaseOrderId)}`}>
            {batch.purchaseOrderId}
          </Link>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 140,
      render: (_, batch) => (
        <div className="stack-cell">
          <span>采购行 #{batch.lineNo}</span>
          <span className="mini-note mono">{batch.skuCode}</span>
        </div>
      ),
    },
    {
      title: '验收合格',
      key: 'qualified',
      width: 110,
      render: (_, batch) => <strong>{batch.acceptedQualifiedQuantity} 个</strong>,
    },
    {
      title: '已上架可卖',
      key: 'listed',
      width: 120,
      render: (_, batch) => <strong>{batch.listedSellableQuantity} 个</strong>,
    },
    {
      title: '待上架',
      key: 'pendingListing',
      width: 110,
      render: (_, batch) => <strong>{batch.pendingListingQuantity} 个</strong>,
    },
    {
      title: '残次品（不可上架）',
      key: 'defective',
      width: 130,
      render: (_, batch) => <span>{batch.defectiveQuantity} 个</span>,
    },
  ];

  const listingColumns: ColumnsType<WarehouseListing> = [
    {
      title: '上架单号',
      key: 'listing',
      width: 130,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.listingId}</span>
          <span className="pill pill-ok">{item.statusLabel}</span>
        </div>
      ),
    },
    {
      title: '批次 / 采购单',
      key: 'batch',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.shipmentBatchId}</span>
          <Link className="mono" to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}>
            {item.purchaseOrderId}
          </Link>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 140,
      render: (_, item) => (
        <div className="stack-cell">
          <span>采购行 #{item.lineNo}</span>
          <span className="mini-note mono">{item.skuCode}</span>
        </div>
      ),
    },
    {
      title: '仓库',
      key: 'warehouse',
      width: 110,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.warehouseName}</span>
          <span className="mini-note mono">{item.warehouseId}</span>
        </div>
      ),
    },
    {
      title: '上架数量',
      key: 'quantity',
      width: 120,
      render: (_, item) => <strong>{item.listedQuantity} 个</strong>,
    },
    {
      title: '店铺恢复事件',
      key: 'storeEvent',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          {item.storeRecoveryEventId ? (
            <span className="pill pill-ok">首次恢复 #{item.storeRecoveryEventId}</span>
          ) : (
            <span className="mini-note">不重复恢复（已恢复）</span>
          )}
          <span className="mini-note">店铺只读，不占用库存</span>
        </div>
      ),
    },
    {
      title: '操作人 / 时间',
      key: 'operator',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.listedBy.operatorName}（{item.listedBy.roleLabel}）</span>
          <span className="mini-note">{formatDateTime(item.listedAt)}</span>
        </div>
      ),
    },
    {
      title: '来源',
      key: 'source',
      width: 150,
      render: (_, item) => <DataSourceTag kind={item.dataSource} label={item.dataSourceLabel} />,
    },
  ];

  const currentContext = contexts.find((item) => item.warehouseId === warehouseId) ?? null;
  const limit = selectedBatch
    ? Math.min(selectedBatch.remainingReceivableQuantity, selectedBatch.lineReceivableRemainingQuantity)
    : 0;
  const confirmDisabled = !canConfirm || busy || !selectedBatch || quantity === null || quantity < 1;
  const acceptanceTotal = (qualifiedQuantity ?? 0) + (defectiveQuantity ?? 0);
  const acceptanceLimit = selectedAcceptanceBatch?.pendingAcceptanceQuantity ?? 0;
  const acceptanceDisabled = !canAccept || acceptanceBusy || !selectedAcceptanceBatch
    || acceptanceTotal < 1;
  const listingLimit = selectedListingBatch?.pendingListingQuantity ?? 0;
  const listingDisabled = !canList || listingBusy || !selectedListingBatch
    || listingQuantity === null || listingQuantity < 1;

  return (
    <div className="page warehouse-page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">仓库作业 · 仓库上下文 · 待收货批次 · 实收未验收 · 验收（合格/残次）· 上架可卖</div>
          <h1 className="page-title">仓库作业</h1>
          <p className="page-subtitle">
            当前仓库上下文只展示发往该仓的待收货批次。仓库确认实收受批次剩余量（供应商声明发货减本批已实收）与采购行可收余量
            （下单量减累计实收减已取消未发）双重限制；允许在剩余量内分批实收，剩余未收继续留在在途。
            收货只记录已实收未验收，不增加可卖库存或已验收成本；仓库可在实收未验收数量内分批录入验收合格量与残次品量，
            验收合格进入本仓待上架库存桶、残次进入残次品库存桶并自动生成待处理到货破损差异；验收不产生可卖库存、不改变预付款。
            仓库可在当前仓库上下文内把验收合格且未上架的数量分批上架，只在同一仓库把待上架转为可卖库存；
            首次使主推 SKU 全仓可卖库存由 0 变正时写入一条店铺库存恢复事件，不重复写入，店铺不占用、不扣减库存。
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

      {!canAccept && me && (
        <div className="readonly-notice warehouse-acceptance-role-note" role="note" aria-label="仓库验收角色提示">
          <LockOutlined />
          <span>
            只有仓库角色可以录入验收；当前角色「{me.roleLabel}」
            {me.readOnly ? '为只读角色' : '无权录入验收'}。
            老板与店铺只读，采购与财务不能代替仓库验收，只能只读查看验收记录、待上架/残次品库存与已验收成本。
          </span>
        </div>
      )}

      {!canList && me && (
        <div className="readonly-notice warehouse-listing-role-note" role="note" aria-label="仓库上架角色提示">
          <LockOutlined />
          <span>
            只有仓库角色可以上架；当前角色「{me.roleLabel}」
            {me.readOnly ? '为只读角色' : '无权上架'}。
            老板与店铺只读，采购与财务不能代替仓库上架，只能只读查看待上架、上架可卖与残次品数量。
          </span>
        </div>
      )}

      {actionMessage && (
        <div className="po-success" role="status">
          {actionMessage}
        </div>
      )}
      {acceptanceMessage && (
        <div className="po-success" role="status" aria-label="验收结果">
          {acceptanceMessage}
        </div>
      )}
      {listingMessage && (
        <div className="po-success" role="status" aria-label="上架结果">
          {listingMessage}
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
              <span>待上架</span>
              <strong>{worklist.pendingListingQuantity} 个</strong>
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
                未验收数量 = 本仓累计实收 - 已验收（合格 + 残次）。验收合格进入待上架库存桶、残次进入残次品库存桶；
                上架由仓库在本仓把待上架转为可卖库存；验收与上架不改变预付款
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

          <section className="panel warehouse-acceptance-pending" aria-label="本仓待验收批次">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓待验收批次（{worklist.warehouseName}）
                <span className="pill pill-amber">待验收</span>
                <DataSourceTag kind="WAREHOUSE_ACCEPTANCE_ACTION" label="仓库验收动作" />
              </h2>
              <span className="panel-hint">
                仓库可在实收未验收数量内分批录入本次验收合格量与残次品量；合格+残次合计不得超过该批次未验收量，
                超量由服务端 409 拒绝且无副作用
              </span>
            </div>

            {!canAccept && (
              <div className="readonly-notice warehouse-acceptance-pending-role-note" role="note"
                   aria-label="待验收批次只读提示">
                <LockOutlined />
                <span>
                  当前角色「{me?.roleLabel ?? ''}」只读查看待验收批次与验收记录；只有仓库角色可以录入验收。
                </span>
              </div>
            )}

            {canAccept && pendingAcceptanceBatches.length === 0 && (
              <div className="readonly-notice warehouse-state-note" role="note"
                   aria-label="仓库验收状态提示">
                <LockOutlined />
                <span>
                  {worklist.warehouseName}当前没有待验收批次：可能尚未确认实收、批次尚未全部实收，
                  或实收数量已全部完成验收。待验收数量为 0 时服务端拒绝继续验收。
                </span>
              </div>
            )}

            {pendingAcceptanceBatches.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无待验收批次；已实收未验收的批次确认实收后在此显示，已完成的验收见下方「本仓验收记录」。
              </p>
            ) : (
              <Table<WarehouseReceiptBatch>
                rowKey="shipmentBatchId"
                size="small"
                pagination={false}
                columns={pendingAcceptanceColumns}
                dataSource={pendingAcceptanceBatches}
                scroll={{ x: 900 }}
              />
            )}

            <div className="po-shipment-form warehouse-receipt-form" role="group" aria-label="录入仓库验收">
              <div className="po-field">
                <span className="po-field-label">待验收批次（仅 {worklist.warehouseName}）</span>
                <select
                  className="po-select"
                  aria-label="待验收批次"
                  value={selectedAcceptanceBatch?.shipmentBatchId ?? ''}
                  disabled={!canAccept || acceptanceBusy || pendingAcceptanceBatches.length === 0}
                  onChange={(event) => {
                    setSelectedAcceptanceBatchId(event.target.value);
                    setQualifiedQuantity(null);
                    setDefectiveQuantity(null);
                    setAcceptanceError(null);
                    setAcceptanceMessage(null);
                  }}
                >
                  {pendingAcceptanceBatches.length === 0 && <option value="">当前仓库暂无待验收批次</option>}
                  {pendingAcceptanceBatches.map((batch) => (
                    <option key={batch.shipmentBatchId} value={batch.shipmentBatchId}>
                      {batch.shipmentBatchId} · {batch.purchaseOrderId} 采购行 #{batch.lineNo} · {batch.skuCode} ·
                      实收 {batch.warehouseReceivedQuantity} 个 · 待验收 {batch.pendingAcceptanceQuantity} 个
                    </option>
                  ))}
                </select>
              </div>
              <div className="po-field">
                <span className="po-field-label">本次验收合格数量（非负整数，进入待上架）</span>
                <InputNumber
                  aria-label="本次验收合格数量"
                  min={0}
                  precision={0}
                  value={qualifiedQuantity}
                  disabled={!canAccept || acceptanceBusy || !selectedAcceptanceBatch}
                  onChange={(value) => {
                    setQualifiedQuantity(typeof value === 'number' ? value : null);
                    setAcceptanceError(null);
                  }}
                  style={{ width: '100%' }}
                />
              </div>
              <div className="po-field">
                <span className="po-field-label">本次验收残次数量（非负整数，进入残次品并生成破损差异）</span>
                <InputNumber
                  aria-label="本次验收残次数量"
                  min={0}
                  precision={0}
                  value={defectiveQuantity}
                  disabled={!canAccept || acceptanceBusy || !selectedAcceptanceBatch}
                  onChange={(value) => {
                    setDefectiveQuantity(typeof value === 'number' ? value : null);
                    setAcceptanceError(null);
                  }}
                  style={{ width: '100%' }}
                />
              </div>
              <div className="po-shipment-submit">
                <Button
                  type="primary"
                  disabled={acceptanceDisabled}
                  loading={acceptanceBusy}
                  onClick={() => void recordAcceptance()}
                >
                  确认验收
                </Button>
                <span className="mini-note" aria-label="本次验收上限提示">
                  {!canAccept
                    ? '只有仓库角色可以录入验收；老板与店铺只读，采购与财务不能代替仓库验收。'
                    : !selectedAcceptanceBatch
                      ? '当前仓库没有待验收批次；请先由仓库确认实收，待验收数量大于 0 后才能录入验收。'
                      : `当前批次 ${selectedAcceptanceBatch.shipmentBatchId} 待验收 ${acceptanceLimit} 个；`
                        + `本次验收合格 ${qualifiedQuantity ?? 0} 个 + 残次 ${defectiveQuantity ?? 0} 个 = ${acceptanceTotal} 个；`
                        + (acceptanceTotal > acceptanceLimit
                          ? `已超过待验收量 ${acceptanceLimit} 个，提交后服务端将 409 拒绝且无副作用。`
                          : '合格进入待上架库存桶、残次进入残次品库存桶并自动生成待处理到货破损差异；'
                            + '不产生可卖库存、不触发店铺恢复、不改变预付款。')}
                </span>
              </div>
            </div>

            {acceptanceError && (
              <div className="po-action-error warehouse-action-error" role="alert">
                <strong>仓库验收被拒绝（{acceptanceError.code} · HTTP {acceptanceError.status}）</strong>
                <span>{acceptanceError.message}</span>
              </div>
            )}
          </section>

          <section className="panel warehouse-acceptance-records" aria-label="本仓验收记录">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓验收记录
                <span className="count-chip">{worklist.acceptanceCount} 条</span>
                <DataSourceTag kind="WAREHOUSE_ACCEPTANCE_ACTION" label="仓库验收动作" />
              </h2>
              <span className="panel-hint">
                每次验收记录仓库、批次、本次验收合格量、残次品量、操作人与时间；验收合格进入待上架库存桶，
                残次进入残次品库存桶并自动生成待处理到货破损差异
              </span>
            </div>
            {worklist.acceptances.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无验收记录；仓库在待验收批次录入验收结果后按时间顺序列出。
              </p>
            ) : (
              <Table<WarehouseAcceptance>
                rowKey="acceptanceId"
                size="small"
                pagination={false}
                columns={acceptanceRecordColumns}
                dataSource={worklist.acceptances}
                scroll={{ x: 1080 }}
              />
            )}
          </section>

          <section className="panel warehouse-discrepancies" aria-label="本仓待处理到货破损差异">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓待处理到货破损差异
                <span className="count-chip">{worklist.pendingDiscrepancyCount} 条</span>
                <span className="pill pill-amber">待处理</span>
              </h2>
              <span className="panel-hint">
                验收残次自动生成数量等于本次残次品量的到货破损差异；待处理时不退款、不取消、不补发，
                 由采购在采购单详情处理为「退款、不补发」（T11）；本页只读，上架由 T10 交付，
                 退款到账由财务确认（T12），全部关闭条件满足后采购单自动关闭
              </span>
            </div>
            {worklist.discrepancies.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无待处理到货破损差异；验收录入残次数量后自动生成。
              </p>
            ) : (
              <Table<DiscrepancyItem>
                rowKey="discrepancyId"
                size="small"
                pagination={false}
                columns={discrepancyColumns}
                dataSource={worklist.discrepancies}
                scroll={{ x: 980 }}
              />
            )}
          </section>

          <section className="panel warehouse-listing-pending" aria-label="本仓待上架批次">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓待上架批次与上架（{worklist.warehouseName}）
                <span className="count-chip">{pendingListingBatches.length} 批</span>
                <DataSourceTag kind="WAREHOUSE_LISTING_ACTION" label="仓库上架动作" />
              </h2>
              <span className="panel-hint">
                只有仓库角色可在当前仓库上下文内，把验收合格且未上架的数量分批上架；上架只在同一仓库把 PENDING_LISTING
                转为 SELLABLE，未验收、残次品、跨仓与超过待上架数量的请求由服务端 409 拒绝且无副作用
              </span>
            </div>

            {!canList && (
              <div className="readonly-notice warehouse-listing-pending-role-note" role="note"
                   aria-label="待上架批次只读提示">
                <LockOutlined />
                <span>
                  当前角色「{me?.roleLabel ?? ''}」只读查看待上架批次与上架记录；只有仓库角色可以上架。
                </span>
              </div>
            )}

            {canList && pendingListingBatches.length === 0 && (
              <div className="readonly-notice warehouse-state-note" role="note"
                   aria-label="仓库上架状态提示">
                <LockOutlined />
                <span>
                  {worklist.warehouseName}当前没有待上架批次：可能尚无验收合格数量，或验收合格已全部上架。
                  待上架数量为 0 时服务端拒绝上架。
                </span>
              </div>
            )}

            {pendingListingBatches.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无待上架批次；验收合格数量进入待上架库存桶后在此显示，已完成的上架见下方「本仓上架记录」。
              </p>
            ) : (
              <Table<WarehouseReceiptBatch>
                rowKey="shipmentBatchId"
                size="small"
                pagination={false}
                columns={listingBatchColumns}
                dataSource={pendingListingBatches}
                scroll={{ x: 760 }}
              />
            )}

            <div className="po-shipment-form warehouse-receipt-form" role="group" aria-label="确认上架">
              <div className="po-field">
                <span className="po-field-label">待上架批次（仅 {worklist.warehouseName}）</span>
                <select
                  className="po-select"
                  aria-label="待上架批次"
                  value={selectedListingBatch?.shipmentBatchId ?? ''}
                  disabled={!canList || listingBusy || pendingListingBatches.length === 0}
                  onChange={(event) => {
                    setSelectedListingBatchId(event.target.value);
                    setListingQuantity(null);
                    setListingError(null);
                    setListingMessage(null);
                  }}
                >
                  {pendingListingBatches.length === 0 && <option value="">当前仓库暂无待上架批次</option>}
                  {pendingListingBatches.map((batch) => (
                    <option key={batch.shipmentBatchId} value={batch.shipmentBatchId}>
                      {batch.shipmentBatchId} · {batch.purchaseOrderId} 采购行 #{batch.lineNo} · {batch.skuCode} ·
                      验收合格 {batch.acceptedQualifiedQuantity} 个 · 已上架 {batch.listedSellableQuantity} 个 ·
                      待上架 {batch.pendingListingQuantity} 个
                    </option>
                  ))}
                </select>
              </div>
              <div className="po-field">
                <span className="po-field-label">本次上架数量（正整数，转为同仓可卖库存）</span>
                <InputNumber
                  aria-label="本次上架数量"
                  min={1}
                  precision={0}
                  value={listingQuantity}
                  disabled={!canList || listingBusy || !selectedListingBatch}
                  onChange={(value) => {
                    setListingQuantity(typeof value === 'number' ? value : null);
                    setListingError(null);
                  }}
                  style={{ width: '100%' }}
                />
              </div>
              <div className="po-shipment-submit">
                <Button
                  type="primary"
                  disabled={listingDisabled}
                  loading={listingBusy}
                  onClick={() => void recordListing()}
                >
                  确认上架
                </Button>
                <span className="mini-note" aria-label="本次上架上限提示">
                  {!canList
                    ? '只有仓库角色可以上架；老板与店铺只读，采购与财务不能代替仓库上架。'
                    : !selectedListingBatch
                      ? '当前仓库没有待上架批次；验收合格且未上架数量大于 0 后才能上架。'
                      : `当前批次 ${selectedListingBatch.shipmentBatchId} 待上架 ${listingLimit} 个`
                        + `（验收合格 ${selectedListingBatch.acceptedQualifiedQuantity} 个 - 已上架 `
                        + `${selectedListingBatch.listedSellableQuantity} 个），残次 `
                        + `${selectedListingBatch.defectiveQuantity} 个不可上架；本次上架 ${listingQuantity ?? 0} 个`
                        + (listingQuantity !== null && listingQuantity > listingLimit
                          ? `，已超过待上架 ${listingLimit} 个，提交后服务端将 409 拒绝且无副作用。`
                          : '，提交后在同一仓库把 PENDING_LISTING 转为 SELLABLE；不改变残次品、已验收成本或预付款。')}
                </span>
              </div>
            </div>

            {listingError && (
              <div className="po-action-error warehouse-action-error" role="alert">
                <strong>仓库上架被拒绝（{listingError.code} · HTTP {listingError.status}）</strong>
                <span>{listingError.message}</span>
              </div>
            )}
          </section>

          <section className="panel warehouse-listing-records" aria-label="本仓上架记录">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓上架记录
                <span className="count-chip">{worklist.listingCount} 条</span>
                <DataSourceTag kind="WAREHOUSE_LISTING_ACTION" label="仓库上架动作" />
              </h2>
              <span className="panel-hint">
                每次上架记录仓库、批次、数量、操作人与时间；同一仓库 PENDING_LISTING 转出、SELLABLE 转入各写一条不可变库存流水；
                首次上架使主推 SKU 全仓可卖库存由 0 变正时写入一条店铺库存恢复事件
              </span>
            </div>
            {worklist.listings.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无上架记录；仓库确认上架后按时间顺序列出。
              </p>
            ) : (
              <Table<WarehouseListing>
                rowKey="listingId"
                size="small"
                pagination={false}
                columns={listingColumns}
                dataSource={worklist.listings}
                scroll={{ x: 1120 }}
              />
            )}
          </section>

          <section className="panel warehouse-inventory-buckets" aria-label="本仓库存桶（待上架 / 可卖 / 残次）">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓库存桶（{worklist.warehouseName}）
                <span className="pill pill-ghost">待上架 / 可卖 / 残次品</span>
              </h2>
              <span className="panel-hint">
                验收合格进入验收合格待上架（PENDING_LISTING）库存桶，上架在同一仓库把待上架转为可卖库存（SELLABLE），
                残次进入残次品（DEFECTIVE）库存桶；未验收数量不进入任何库存桶
              </span>
            </div>
            {worklist.inventoryBuckets.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库尚无与实收批次关联的内部 SKU 库存桶；确认实收与验收后显示。
              </p>
            ) : (
              <Table<InventoryBucket>
                rowKey="skuCode"
                size="small"
                pagination={false}
                columns={inventoryBucketColumns}
                dataSource={worklist.inventoryBuckets}
                scroll={{ x: 860 }}
              />
            )}
          </section>

          <section className="panel warehouse-inventory-movements" aria-label="本仓验收库存流水">
            <div className="panel-head">
              <h2 className="panel-title">
                本仓验收库存流水
                <span className="pill pill-ghost">不可变 · 只追加</span>
              </h2>
              <span className="panel-hint">
                每次验收合格入待上架、残次入残次品各写一条不可变库存流水；每次上架另写待上架转出与可卖转入两条流水，
                记录数量变化、关联单号、操作人与时间；不改变残次品、已验收成本或预付款
              </span>
            </div>
            {worklist.inventoryMovements.length === 0 ? (
              <p className="mini-note" role="note">
                当前仓库暂无验收库存流水；录入验收后追加。
              </p>
            ) : (
              <Table<InventoryMovement>
                rowKey="movementId"
                size="small"
                pagination={false}
                columns={movementColumns}
                dataSource={worklist.inventoryMovements}
                scroll={{ x: 900 }}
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

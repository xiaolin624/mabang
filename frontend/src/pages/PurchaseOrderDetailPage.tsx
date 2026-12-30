import { useEffect, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { Button, Popover, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  ArrowLeftOutlined,
  InfoCircleOutlined,
  LockOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { apiGet, apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  PurchaseOrderAcceptedCostLine,
  PurchaseOrderDetail,
  PurchaseOrderPlatformActionResult,
  TimelinePage as TimelinePageData,
  WarehouseAcceptance,
  WarehouseListing,
} from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { DiscrepancyPanel } from '../components/DiscrepancyPanel';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { QuantityChainPanel } from '../components/QuantityChain';
import { ShipmentBatchesPanel } from '../components/ShipmentBatchesPanel';
import { TimelineList } from '../components/TimelineList';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * T5/T6/T7/T9/T10 采购单详情：采购单头、冻结货源的采购行、仓库分配、补货建议/覆盖依据与独立数量口径；
 * T6 增加模拟下单、订单拉取（模拟视为已支付）、预付款与财务只读视图；
 * T7 增加模拟供应商分批发货：采购按采购行创建批次并指定目的仓，展示模拟物流、仓配余量与未发余量。
 * T9 增加验收记录、待上架/残次数量、自动生成的待处理到货破损差异与已验收成本（按合格量 × 冻结单价）。
 * T10 增加上架记录，待上架随上架减少、上架可卖接真实上架数，并展示店铺恢复情况；上架不改变成本或预付款。
 * T11 增加未发（SHORT）差异创建、两类差异的「退款、不补发」处理、取消未发对数量链的影响与供应商待退只读汇总。
 * 阶段由服务端从事实派生（待模拟下单/待拉取订单/待发货/履约中）；所有数量与金额均由服务端计算。
 */
export default function PurchaseOrderDetailPage() {
  const { purchaseOrderId } = useParams<{ purchaseOrderId: string }>();
  const location = useLocation();
  const { operatorId, me } = useOperator();
  const [order, setOrder] = useState<PurchaseOrderDetail | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const [actionError, setActionError] = useState<ApiRequestError | null>(null);
  const [actionBusy, setActionBusy] = useState<'simulate' | 'pull' | null>(null);
  const [timeline, setTimeline] = useState<TimelinePageData | null>(null);
  const [timelineError, setTimelineError] = useState<ApiRequestError | null>(null);
  const createdMessage =
    (location.state as { createdMessage?: string } | null)?.createdMessage ?? null;

  const canSimulate = me?.permissions.includes('SIMULATE_PLATFORM_ORDER') === true;
  const canPull = me?.permissions.includes('PULL_PLATFORM_ORDER') === true;
  const canCreateShipment = me?.permissions.includes('CREATE_SHIPMENT_BATCH') === true;
  const canCreateShort = me?.permissions.includes('CREATE_SHORT_DISCREPANCY') === true;
  const canProcess = me?.permissions.includes('PROCESS_DISCREPANCY') === true;
  const isPurchaser = me?.role === 'PURCHASER';

  async function runPlatformAction(kind: 'simulate' | 'pull') {
    if (!operatorId || !purchaseOrderId || actionBusy) {
      return;
    }
    setActionBusy(kind);
    setActionError(null);
    setActionMessage(null);
    try {
      const result = await apiPost<PurchaseOrderPlatformActionResult>(
        `/api/purchase-orders/${encodeURIComponent(purchaseOrderId)}/${kind === 'simulate' ? 'simulate-order' : 'pull-order'}`,
        operatorId,
        {},
      );
      setOrder(result.purchaseOrder);
      setActionMessage(result.message);
    } catch (requestError: unknown) {
      setActionError(asApiError(requestError));
    } finally {
      setActionBusy(null);
    }
  }

  useEffect(() => {
    if (!operatorId || !purchaseOrderId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<PurchaseOrderDetail>(
      `/api/purchase-orders/${encodeURIComponent(purchaseOrderId)}`,
      operatorId,
    )
      .then((result) => {
        if (!cancelled) {
          setOrder(result);
        }
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setError(asApiError(requestError));
          setOrder(null);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, purchaseOrderId, reloadTick]);

  // T13 统一时间线：与全局时间线使用同一组审计事件（服务端同一事件模型）；采购单任一动作更新后重新读取。
  useEffect(() => {
    if (!operatorId || !purchaseOrderId || !order) {
      return undefined;
    }
    let cancelled = false;
    setTimelineError(null);
    apiGet<TimelinePageData>(
      `/api/purchase-orders/${encodeURIComponent(purchaseOrderId)}/timeline`,
      operatorId,
      { page: 1, size: 100 },
    )
      .then((result) => {
        if (!cancelled) {
          setTimeline(result);
        }
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setTimelineError(asApiError(requestError));
          setTimeline(null);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, purchaseOrderId, order]);

  // 支持从总览下钻到具体差异/批次锚点与采购单时间线。
  useEffect(() => {
    if (!order || !location.hash) {
      return undefined;
    }
    const targetId = decodeURIComponent(location.hash.replace(/^#/, ''));
    const timer = window.setTimeout(() => {
      document.getElementById(targetId)?.scrollIntoView({ block: 'start', behavior: 'smooth' });
    }, 180);
    return () => window.clearTimeout(timer);
  }, [order, location.hash, timeline]);

  const pageHead = (
    <div className="page-head">
      <div>
        <div className="page-eyebrow">采购单详情 · 独立数量链 · 模拟下单/订单拉取/预付款 · 模拟供应商分批发货 · 仓库验收/残次/已验收成本 · 上架可卖</div>
        <h1 className="page-title">采购单 {purchaseOrderId}</h1>
        <p className="page-subtitle">
          采购单只对应一个供应商；下单量、平台已付量、供应商声明发货量、在途、仓库实收、验收合格、上架可卖、残次、
          已取消未发与已结算各自独立。阶段是从事实派生的显示摘要，不是覆盖数量的唯一状态。
          模拟下单、订单拉取与模拟供应商分批发货是采购执行的模拟平台动作，不代表真实交易、真实付款或真实物流。
          验收合格由仓库录入后进入待上架库存桶，残次进入残次品库存桶并自动生成待处理破损差异；
          仓库在当前仓库上下文内把验收合格且未上架的数量上架后，待上架减少、上架可卖增加，首次使全仓可卖库存由 0 变正
          时店铺由断货变为在售；已验收成本只按验收合格量 × 采购行冻结单价确认，上架不改变残次品、已验收成本或预付款。
          采购可对未发余量创建未发差异，并把两类差异都处理为「退款、不补发」；已验收成本只按验收合格量 ×
          采购行冻结单价确认，上架不改变残次品、已验收成本或预付款。
        </p>
        <div className="page-crumbs">
          <Link to="/purchase-orders">
            <ArrowLeftOutlined /> 返回采购单列表
          </Link>
        </div>
      </div>
      {order && (
        <div className="page-actions">
          <Button icon={<ReloadOutlined />} onClick={() => setReloadTick((tick) => tick + 1)}>
            刷新采购单
          </Button>
          <Popover
            title="数据口径：五类数据来源"
            trigger="click"
            content={<DataSourceLegend items={order.dataSourceLegend} />}
          >
            <Button icon={<InfoCircleOutlined />}>数据口径说明</Button>
          </Popover>
        </div>
      )}
    </div>
  );

  if (error) {
    return (
      <div className="page">
        {pageHead}
        <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
      </div>
    );
  }

  if (!order) {
    return (
      <div className="page">
        {pageHead}
        <LoadingBlock text="正在读取采购单、冻结货源与独立数量口径…" />
      </div>
    );
  }

  const replenishmentLines = order.lines.filter((line) => line.replenishment !== null);
  const platformOrder = order.platformOrder;
  const prepayment = order.prepayment;
  const boundary = order.fulfillmentBoundary;

  const acceptanceColumns: ColumnsType<WarehouseAcceptance> = [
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
      title: '批次 / 仓库',
      key: 'batch',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.shipmentBatchId}</span>
          <span className="mini-note">{item.warehouseName}（{item.warehouseId}）</span>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span>采购行 #{item.lineNo}</span>
          <span className="mini-note mono">{item.skuCode}</span>
        </div>
      ),
    },
    {
      title: '本次验收（合格 / 残次）',
      key: 'quantity',
      width: 180,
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
      width: 190,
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
      title: '批次 / 仓库',
      key: 'batch',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="mono">{item.shipmentBatchId}</span>
          <span className="mini-note">{item.warehouseName}（{item.warehouseId}）</span>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span>采购行 #{item.lineNo}</span>
          <span className="mini-note mono">{item.skuCode}</span>
        </div>
      ),
    },
    {
      title: '本次上架（待上架 → 可卖）',
      key: 'quantity',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <strong>{item.listedQuantity} 个转为同仓可卖库存</strong>
          <span className="mini-note">PENDING_LISTING → SELLABLE</span>
        </div>
      ),
    },
    {
      title: '店铺恢复事件',
      key: 'storeEvent',
      width: 160,
      render: (_, item) => (
        <span className="mini-note">
          {item.storeRecoveryEventId ? `首次恢复 #${item.storeRecoveryEventId}` : '已恢复，不重复写入'}
        </span>
      ),
    },
    {
      title: '操作人 / 时间',
      key: 'operator',
      width: 190,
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
      width: 160,
      render: (_, item) => (
        <DataSourceTag kind={item.dataSource} label={item.dataSourceLabel} />
      ),
    },
  ];


  const costLineColumns: ColumnsType<PurchaseOrderAcceptedCostLine> = [
    {
      title: '采购行 / 内部 SKU',
      key: 'line',
      width: 190,
      render: (_, item) => (
        <div className="stack-cell">
          <span>采购行 #{item.lineNo}</span>
          <span className="mini-note mono">{item.skuCode} · {item.skuName}</span>
        </div>
      ),
    },
    {
      title: '冻结单价',
      key: 'unitPrice',
      width: 110,
      render: (_, item) => <span className="mono">¥{item.unitPrice}</span>,
    },
    {
      title: '验收合格量',
      key: 'quantity',
      width: 110,
      render: (_, item) => <strong>{item.acceptedQualifiedQuantity} 个</strong>,
    },
    {
      title: '已验收成本',
      key: 'cost',
      width: 130,
      render: (_, item) => <strong className="mono po-price">¥{item.acceptedCost}</strong>,
    },
    {
      title: '计算式',
      key: 'formula',
      width: 230,
      render: (_, item) => <span className="mini-note">{item.formula}</span>,
    },
  ];

  return (
    <div className="page">
      {pageHead}

      {(actionMessage ?? createdMessage) && (
        <div className="po-success" role="status">
          {actionMessage ?? createdMessage}
        </div>
      )}
      {actionError && (
        <div className="po-action-error" role="alert">
          <strong>模拟平台动作被拒绝（{actionError.code}）</strong>
          <span>{actionError.message}</span>
        </div>
      )}

      <section className="panel po-summary" aria-label="采购单摘要">
        <div className="panel-head">
          <h2 className="panel-title">
            采购单摘要
            <span className="pill pill-amber">{order.stage.label}</span>
            <DataSourceTag kind={order.creationDataSource} label={order.creationDataSourceLabel} />
          </h2>
          <span className="panel-hint">
            <DataSourceTag kind={order.stage.dataSource} label={order.stage.dataSourceLabel} />
            <span className="meta-sep">·</span>
            {order.stage.note}
          </span>
        </div>
        <div className="po-meta-grid">
          <div className="po-meta-item">
            <span className="po-meta-label">采购单号</span>
            <strong className="mono">{order.purchaseOrderId}</strong>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">供应商（冻结）</span>
            <strong>{order.supplierName}</strong>
            <span className="mini-note mono">{order.supplierId}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">采购行数</span>
            <strong>{order.lineCount} 个</strong>
            <span className="mini-note">所有行同一供应商</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">下单量合计</span>
            <strong>{order.totalQuantity} 个</strong>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">总金额（服务端计算，两位小数）</span>
            <strong className="mono po-price">¥{order.totalAmount}</strong>
            <span className="mini-note">Σ(冻结单价 × 下单数量)，客户端不能修改</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">阶段</span>
            <strong>{order.stage.label}</strong>
            <span className="mini-note mono">{order.stage.code}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">创建人 / 角色</span>
            <strong>{order.createdBy.operatorName}（{order.createdBy.roleLabel}）</strong>
            <span className="mini-note mono">{order.createdBy.operatorId}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">创建时间（Asia/Shanghai）</span>
            <strong>{formatDateTime(order.createdAt)}</strong>
            <span className="mini-note mono">{order.createdAt}</span>
          </div>
        </div>
      </section>

      <section className="panel po-closing" id="purchase-order-closing" aria-label="采购单关闭与最终对账">
        <div className="panel-head">
          <h2 className="panel-title">
            采购单关闭与最终对账（T12）
            <span
              className={order.closed ? 'pill pill-ok' : 'pill pill-amber'}
              aria-label="采购单关闭状态"
            >
              {order.closed ? '已关闭' : '未关闭'}
            </span>
            <DataSourceTag kind="SERVER_DERIVED" label="服务端派生" />
          </h2>
          <span className="panel-hint">
            关闭条件全部由服务端按真实事实派生；全部满足后由最后一个动作自动关闭，无需额外“关闭”按钮；
            关闭为终态，关闭后所有写入均返回 409
          </span>
        </div>

        <div className="po-shipment-summary" role="list" aria-label="采购单最终对账">
          <div role="listitem" className="po-shipment-summary-item">
            <span>已付（预付款，模拟）</span>
            <strong>¥{prepayment?.amount ?? '0.00'} · {order.quantityChain.platformPaidQuantity} 个</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>已验收成本</span>
            <strong>¥{order.acceptedCost}</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>供应商待退</span>
            <strong>¥{order.supplierPendingRefund}（{order.supplierPendingRefundQuantity} 个）</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>已退款到账</span>
            <strong>¥{order.refundArrivedAmount}（{order.refundArrivedQuantity} 个）</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>待退余额</span>
            <strong>¥{order.supplierRefundOutstandingAmount}</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>可收余量</span>
            <strong>{order.receivableRemainingQuantity} 个</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>待上架</span>
            <strong>{order.quantityChain.pendingListingQuantity} 个</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>上架可卖</span>
            <strong>{order.quantityChain.listedSellableQuantity} 个</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>残次品</span>
            <strong>{order.quantityChain.defectiveQuantity} 个</strong>
          </div>
          <div role="listitem" className="po-shipment-summary-item">
            <span>未发已取消</span>
            <strong>{order.quantityChain.cancelledUnshippedQuantity} 个（未发余量 {order.shipmentSummary.unshippedRemainingQuantity} 个）</strong>
          </div>
        </div>

        <div className="po-meta-grid">
          <div className="po-meta-item">
            <span className="po-meta-label">阶段</span>
            <strong>{order.stage.label}</strong>
            <span className="mini-note mono">{order.stage.code}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">关闭时间</span>
            <strong>{order.closedAt ? formatDateTime(order.closedAt) : '尚未关闭'}</strong>
            <span className="mini-note mono">{order.closedAt ?? '—'}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">关闭触发操作人（最后一个动作）</span>
            <strong>
              {order.closedBy
                ? `${order.closedBy.operatorName}（${order.closedBy.roleLabel}）`
                : '—'}
            </strong>
            <span className="mini-note">{order.closed ? '全部关闭条件满足后自动写入' : '采购单保持打开'}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">退款到账状态</span>
            <strong>{order.refundStatusLabel}</strong>
            <span className="mini-note mono">{order.refundStatus}</span>
          </div>
        </div>

        {order.closed ? (
          <div className="readonly-notice" role="note" aria-label="采购单已关闭终态提示">
            <LockOutlined />
            <span>
              采购单已关闭（终态）：不能创建发货批次、确认实收、录入验收、上架、创建或处理差异，
              也不能确认退款到账；关闭后所有写入均返回 409 并保持终态。
            </span>
          </div>
        ) : (
          <div className="readonly-notice" role="note" aria-label="采购单关闭阻塞原因">
            <LockOutlined />
            <span>
              采购单保持打开：仍有 {order.closeReadiness.blockingReasons.length} 项关闭条件未满足。
              {order.closeReadiness.blockingReasons.length > 0
                ? order.closeReadiness.blockingReasons.join('；')
                : '关闭条件已全部满足，等待最后一个写入动作触发自动关闭。'}
            </span>
          </div>
        )}

        <h3 className="po-subtitle">关闭条件（服务端逐项派生）</h3>
        <ul className="po-order-notes" aria-label="采购单关闭条件">
          {order.closeReadiness.conditions.map((condition) => (
            <li key={condition.code}>
              <strong>{condition.satisfied ? '✓ 已满足' : '✗ 未满足'} · {condition.label}</strong>：
              {condition.detail}
            </li>
          ))}
        </ul>

        {order.refundArrival ? (
          <div className="po-reason" role="note" aria-label="退款到账记录">
            <span>退款到账记录：</span>
            <strong className="mono">{order.refundArrival.refundArrivalId}</strong>
            <span>
              ¥{order.refundArrival.amount}（{order.refundArrival.refundQuantity} 个）·
              {order.refundArrival.statusLabel} · {formatDateTime(order.refundArrival.recordedAt)} ·{' '}
              {order.refundArrival.recordedBy.operatorName}（{order.refundArrival.recordedBy.roleLabel}）
            </span>
            <DataSourceTag
              kind={order.refundArrival.dataSource}
              label={order.refundArrival.dataSourceLabel}
            />
          </div>
        ) : (
          <p className="mini-note" role="note">尚无退款到账记录：已处理差异形成的供应商待退需由财务确认退款到账。</p>
        )}

        {me?.role !== 'FINANCE' && (
          <p className="mini-note" role="note">
            只有财务可在<Link to="/finance">财务确认页</Link>确认退款到账；当前角色「{me?.roleLabel ?? ''}」
            只读查看退款到账与关闭状态。
          </p>
        )}
        {me?.role === 'FINANCE' && (
          <p className="mini-note" role="note">
            退款到账确认入口在<Link to="/finance">财务确认页</Link>：确认前必须没有待处理差异；
            确认只结清待退，其他关闭条件不满足时采购单保持打开。
          </p>
        )}
      </section>

      <section className="panel po-platform" aria-label="模拟平台订单与预付款">
        <div className="panel-head">
          <h2 className="panel-title">
            模拟 1688 平台订单与预付款
            <span className="pill pill-amber">模拟</span>
            <DataSourceTag kind="SIMULATED_PLATFORM_ACTION" label="模拟平台动作" />
          </h2>
          <span className="panel-hint">
            模拟下单只生成待拉取的平台订单；订单拉取在同一事务内视为已支付并只生成一笔预付款；不代表真实交易或真实付款
          </span>
        </div>

        <div className="po-platform-actions" role="group" aria-label="模拟平台动作">
          <Button
            type="primary"
            disabled={!canSimulate || actionBusy !== null || platformOrder !== null || order.closed}
            loading={actionBusy === 'simulate'}
            onClick={() => void runPlatformAction('simulate')}
          >
            模拟下单
          </Button>
          <Button
            type={platformOrder && platformOrder.status === 'PENDING_PULL' ? 'primary' : 'default'}
            disabled={!canPull || actionBusy !== null || platformOrder === null || order.closed}
            loading={actionBusy === 'pull'}
            onClick={() => void runPlatformAction('pull')}
          >
            订单拉取
          </Button>
          <span className="mini-note">
            模拟下单每张采购单仅可执行一次（重复会被拒绝）；订单拉取幂等，重复点击不会生成第二笔预付款。
          </span>
        </div>

        {!isPurchaser && me && (
          <div className="readonly-notice po-platform-role-note" role="note" aria-label="模拟平台动作角色提示">
            <LockOutlined />
            <span>
              只有采购可以执行模拟下单与订单拉取；当前角色「{me.roleLabel}」
              {me.readOnly ? '为只读角色' : '无权执行模拟平台写操作'}。
              {me.role === 'FINANCE'
                ? '财务可只读查看预付款与金额，不能执行模拟下单或订单拉取。'
                : '可以只读查看平台订单、预付款与采购单详情。'}
            </span>
          </div>
        )}

        {platformOrder ? (
          <div className="po-platform-card" aria-label="模拟平台订单">
            <div className="po-platform-head">
              <strong>
                平台订单号（模拟）：
                <span className="mono" aria-label="模拟平台订单号">{platformOrder.platformOrderNo}</span>
              </strong>
              <span className="pill pill-amber" aria-label="平台订单状态">{platformOrder.statusLabel}</span>
              <span className="pill pill-ghost">模拟</span>
              <DataSourceTag kind={platformOrder.dataSource} label={platformOrder.dataSourceLabel} />
            </div>
            <div className="po-meta-grid">
              <div className="po-meta-item">
                <span className="po-meta-label">平台订单状态</span>
                <strong>{platformOrder.statusLabel}</strong>
                <span className="mini-note mono">{platformOrder.status}</span>
              </div>
              <div className="po-meta-item">
                <span className="po-meta-label">模拟下单时间（Asia/Shanghai）</span>
                <strong>{formatDateTime(platformOrder.placedAt)}</strong>
                <span className="mini-note">
                  {platformOrder.placedBy.operatorName}（{platformOrder.placedBy.roleLabel}）· {platformOrder.placedAt}
                </span>
              </div>
              <div className="po-meta-item">
                <span className="po-meta-label">订单拉取时间（模拟视为已支付）</span>
                <strong>{platformOrder.pulledAt ? formatDateTime(platformOrder.pulledAt) : '尚未拉取'}</strong>
                <span className="mini-note">
                  {platformOrder.pulledAt && platformOrder.pulledBy
                    ? `${platformOrder.pulledBy.operatorName}（${platformOrder.pulledBy.roleLabel}）· ${platformOrder.pulledAt}`
                    : '待拉取：不视为已支付，不生成预付款，不能发货或收货'}
                </span>
              </div>
              <div className="po-meta-item">
                <span className="po-meta-label">平台已付量（模拟）</span>
                <strong>{platformOrder.platformPaidQuantity} / {platformOrder.totalQuantity} 个</strong>
                <span className="mini-note">
                  {platformOrder.paid ? '订单已拉取，平台订单视为已支付（模拟）' : '待拉取：平台已付量为 0'}
                </span>
              </div>
              <div className="po-meta-item">
                <span className="po-meta-label">平台订单整单金额（模拟）</span>
                <strong className="mono po-price">¥{platformOrder.totalAmount}</strong>
                <span className="mini-note">{platformOrder.currency} · 由采购单冻结总额生成</span>
              </div>
            </div>
            <ul className="po-order-notes">
              {Object.entries(platformOrder.notes).map(([key, value]) => (
                <li key={key}>{value}</li>
              ))}
            </ul>
          </div>
        ) : (
          <div className="po-platform-empty" role="note">
            尚未模拟下单：采购单没有 1688 平台订单，平台已付量为 0，也没有预付款；不能发货或收货。
          </div>
        )}

        <div className="po-prepayment" aria-label="财务视图 预付款">
          <div className="po-platform-head">
            <strong>财务视图 · 预付款</strong>
            {prepayment ? (
              <>
                <span className="pill pill-ok">已记录（模拟）</span>
                <DataSourceTag kind={prepayment.dataSource} label={prepayment.dataSourceLabel} />
              </>
            ) : (
              <span className="pill pill-ghost">尚未生成</span>
            )}
          </div>
          {prepayment ? (
            <>
              <div className="po-meta-grid">
                <div className="po-meta-item">
                  <span className="po-meta-label">预付款金额（模拟）</span>
                  <strong className="mono po-price" aria-label="预付款金额">¥{prepayment.amount}</strong>
                  <span className="mini-note">{prepayment.currency} · 等于平台订单/采购单整单总额</span>
                </div>
                <div className="po-meta-item">
                  <span className="po-meta-label">平台已付数量</span>
                  <strong>{prepayment.paidQuantity} 个</strong>
                  <span className="mini-note">只生成一笔；重复拉取不会生成第二笔</span>
                </div>
                <div className="po-meta-item">
                  <span className="po-meta-label">预付款编号</span>
                  <strong className="mono">{prepayment.prepaymentId}</strong>
                  <span className="mini-note">状态：{prepayment.statusLabel}</span>
                </div>
                <div className="po-meta-item">
                  <span className="po-meta-label">记录时间 / 操作人</span>
                  <strong>{formatDateTime(prepayment.recordedAt)}</strong>
                  <span className="mini-note">
                    {prepayment.recordedBy.operatorName}（{prepayment.recordedBy.roleLabel}）· {prepayment.recordedAt}
                  </span>
                </div>
              </div>
              <p className="mini-note">{prepayment.note}</p>
            </>
          ) : (
            <p className="mini-note" aria-label="预付款尚未生成说明">
              尚未生成预付款：需由采购完成订单拉取后才会在模拟平台订单视为已支付时生成一笔预付款；未拉取订单不视为已支付，
              平台已付量为 0。本区仅展示预付款；已验收成本只按验收合格量确认，与预付款相互独立；
              供应商待退由已处理为退款、不补发的差异派生（T11）；退款到账由财务在财务对账页确认（T12），
              全部关闭条件满足后采购单自动关闭。
            </p>
          )}
        </div>

        <div className="po-boundary" aria-label="发货与收货状态边界">
          <strong>
            状态边界：{boundary.shipmentAllowed && boundary.receiptAllowed
              ? '允许后续发货与收货'
              : boundary.shipmentAllowed
                ? '允许后续发货，暂不可收货'
                : boundary.receiptAllowed
                  ? '不可发货，允许仓库确认实收'
                  : '不可发货或收货'}
          </strong>
          <span>{boundary.reason}</span>
          <span className="mini-note">{boundary.note}</span>
        </div>
      </section>

      <QuantityChainPanel chain={order.quantityChain} title="采购单独立数量口径" />

      <ShipmentBatchesPanel
        order={order}
        canCreateShipment={canCreateShipment}
        operatorId={operatorId}
        roleLabel={me?.roleLabel ?? ''}
        readOnly={me?.readOnly ?? false}
        onUpdated={(updatedOrder, message) => {
          setOrder(updatedOrder);
          setActionMessage(message);
          setActionError(null);
        }}
      />

      <section className="panel po-acceptances" aria-label="仓库验收与已验收成本">
        <div className="panel-head">
          <h2 className="panel-title">
            仓库验收、残次与已验收成本（T9）
            <span className="pill pill-amber">验收 ≠ 上架</span>
            <DataSourceTag kind="WAREHOUSE_ACCEPTANCE_ACTION" label="仓库验收动作" />
          </h2>
          <span className="panel-hint">
            验收只能由仓库角色在仓库作业页按当前仓库上下文录入；验收合格进入对应仓库待上架库存桶，
            残次进入残次品库存桶并自动生成待处理到货破损差异；上架由仓库在仓库作业页按当前仓库上下文完成，
             差异处理（退款、不补发）由采购在下方差异区完成（T11），退款到账由财务确认，
             采购单在全部关闭条件满足后自动关闭（T12）
          </span>
        </div>

        <div className="po-meta-grid">
          <div className="po-meta-item">
            <span className="po-meta-label">已验收成本（只按合格量 × 冻结单价）</span>
            <strong className="mono po-price" aria-label="采购单已验收成本">¥{order.acceptedCost}</strong>
            <span className="mini-note">{order.acceptedCostNote}</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">验收合格</span>
            <strong>{order.quantityChain.acceptedQualifiedQuantity} 个</strong>
            <span className="mini-note">进入对应仓库验收合格待上架库存桶</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">待上架</span>
            <strong>{order.quantityChain.pendingListingQuantity} 个</strong>
            <span className="mini-note">上架在同一仓库把待上架转为可卖库存（T10）；验收合格 - 已上架可卖</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">残次品</span>
            <strong>{order.quantityChain.defectiveQuantity} 个</strong>
            <span className="mini-note">进入对应仓库残次品库存桶，不计入成本</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">未验收</span>
            <strong>{order.quantityChain.receivedNotAcceptedQuantity} 个</strong>
            <span className="mini-note">实收 - 验收合格 - 残次；不进入待上架或可卖库存</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">上架可卖</span>
            <strong>{order.quantityChain.listedSellableQuantity} 个</strong>
            <span className="mini-note">只由仓库上架产生；首次大于 0 时店铺由断货变为在售，不重复恢复</span>
          </div>
        </div>

        {me?.role !== 'WAREHOUSE' && (
          <div className="readonly-notice po-acceptance-role-note" role="note" aria-label="验收角色提示">
            <LockOutlined />
            <span>
              当前角色「{me?.roleLabel ?? ''}」只读查看验收记录与已验收成本；只有仓库角色可以在
              <Link to="/warehouse">仓库验收页</Link>按当前仓库上下文录入验收。
            </span>
          </div>
        )}
        {me?.role === 'WAREHOUSE' && (
          <p className="mini-note" role="note">
            验收入口在<Link to="/warehouse">仓库验收页</Link>：选择当前仓库上下文中的待验收批次，
            分批录入本次验收合格数量与残次数量。
          </p>
        )}

        <h3 className="po-subtitle">已验收成本明细（只按验收合格量确认）</h3>
        {order.acceptedCostLines.length === 0 ? (
          <p className="mini-note" role="note">本单尚无验收记录，已验收成本为 ¥0.00。</p>
        ) : (
          <Table<PurchaseOrderAcceptedCostLine>
            rowKey="lineId"
            size="small"
            pagination={false}
            columns={costLineColumns}
            dataSource={order.acceptedCostLines}
            scroll={{ x: 760 }}
          />
        )}

        <h3 className="po-subtitle">验收记录（仓库、批次、合格/残次数量、操作人与时间）</h3>
        {order.acceptances.length === 0 ? (
          <p className="mini-note" role="note">
            本单尚无验收记录；仓库在仓库作业页确认实收并录入验收后按时间顺序列出。
          </p>
        ) : (
          <Table<WarehouseAcceptance>
            rowKey="acceptanceId"
            size="small"
            pagination={false}
            columns={acceptanceColumns}
            dataSource={order.acceptances}
            scroll={{ x: 980 }}
          />
        )}

        <DiscrepancyPanel
          order={order}
          operatorId={operatorId}
          canCreateShort={canCreateShort}
          canProcess={canProcess}
          roleLabel={me?.roleLabel ?? ''}
          readOnly={me?.readOnly ?? false}
          onUpdated={(updatedOrder, message) => {
            setOrder(updatedOrder);
            setActionMessage(message);
            setActionError(null);
          }}
        />
      </section>

      <section className="panel po-listings" aria-label="仓库上架记录">
        <div className="panel-head">
          <h2 className="panel-title">
            仓库上架与店铺可卖（T10）
            <span className="pill pill-amber">上架 = 待上架 → 可卖</span>
            <DataSourceTag kind="WAREHOUSE_LISTING_ACTION" label="仓库上架动作" />
          </h2>
          <span className="panel-hint">
            只有仓库角色可以在当前仓库上下文内，把验收合格且未上架的数量分批上架；上架只在同一仓库把
            PENDING_LISTING 转为 SELLABLE。未验收、残次品、跨仓与超过待上架数量的请求由服务端 409 拒绝；
            上架不改变残次品、已验收成本或预付款，店铺只读展示可卖库存，不占用、不扣减库存。
          </span>
        </div>
        <div className="po-meta-grid">
          <div className="po-meta-item">
            <span className="po-meta-label">验收合格</span>
            <strong>{order.quantityChain.acceptedQualifiedQuantity} 个</strong>
            <span className="mini-note">来自仓库验收记录（T9）</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">已上架可卖</span>
            <strong>{order.quantityChain.listedSellableQuantity} 个</strong>
            <span className="mini-note">来自本单上架记录；等于深圳仓与义乌仓上架合计</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">待上架</span>
            <strong>{order.quantityChain.pendingListingQuantity} 个</strong>
            <span className="mini-note">验收合格 - 已上架可卖；上架后归零</span>
          </div>
          <div className="po-meta-item">
            <span className="po-meta-label">残次品（不可上架）</span>
            <strong>{order.quantityChain.defectiveQuantity} 个</strong>
            <span className="mini-note">保留在残次品库存桶，不进入可卖库存</span>
          </div>
        </div>

        {me?.role !== 'WAREHOUSE' && (
          <div className="readonly-notice po-listing-role-note" role="note" aria-label="上架角色提示">
            <LockOutlined />
            <span>
              当前角色「{me?.roleLabel ?? ''}」只读查看上架记录与可卖数量；只有仓库角色可以在
              <Link to="/warehouse">仓库上架入口</Link>按当前仓库上下文执行上架。
            </span>
          </div>
        )}
        {me?.role === 'WAREHOUSE' && (
          <p className="mini-note" role="note">
            上架入口在<Link to="/warehouse">仓库上架入口</Link>：选择当前仓库上下文中的待上架批次，
            填写本次上架数量并确认；上架数量不得超过该批次验收合格且未上架的数量。
          </p>
        )}

        <h3 className="po-subtitle">上架记录（仓库、批次、数量、操作人与时间）</h3>
        {order.listings.length === 0 ? (
          <p className="mini-note" role="note">
            本单尚无上架记录；仓库在仓库作业页按当前仓库上下文上架验收合格待上架数量后按时间顺序列出。
            上架前店铺可卖库存不计入待上架、实收或验收合格数量。
          </p>
        ) : (
          <Table<WarehouseListing>
            rowKey="listingId"
            size="small"
            pagination={false}
            columns={listingColumns}
            dataSource={order.listings}
            scroll={{ x: 1080 }}
          />
        )}
      </section>

      {replenishmentLines.length > 0 && (
        <section className="panel po-replenishment" aria-label="补货建议与覆盖依据">
          <div className="panel-head">
            <h2 className="panel-title">补货建议与覆盖依据（T4 服务端计算）</h2>
            <span className="panel-hint">
              采购覆盖原因随采购单保留并进入审计；覆盖数量只用于本次采购，不修改销量、库存或既有采购单
            </span>
          </div>
          {replenishmentLines.map((line) => {
            const replenishment = line.replenishment!;
            const override = replenishment.override;
            return (
              <div className="po-replenishment-item" key={line.lineId}>
                <div className="po-replenishment-head">
                  <strong>
                    <span className="mono">{line.skuCode}</span> · {line.skuName}
                  </strong>
                  <span className="pill pill-ghost">数量来源：{line.creationQuantitySourceLabel}</span>
                  <DataSourceTag
                    kind={replenishment.dataSource}
                    label={replenishment.dataSourceLabel}
                  />
                </div>
                <div className="po-meta-grid">
                  <div className="po-meta-item">
                    <span className="po-meta-label">补货建议数量</span>
                    <strong>{replenishment.suggestedQuantity} 个</strong>
                    <span className="mini-note">创建采购单时的服务端建议</span>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">补货生效数量（本次采购使用）</span>
                    <strong>{replenishment.effectiveQuantity} 个</strong>
                    <span className="mini-note">建议或最新采购覆盖</span>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">公式与展开计算</span>
                    <code className="po-formula">{replenishment.formulaExpanded}</code>
                  </div>
                  {replenishment.inputs?.incomingNotAccepted !== undefined && (
                    <div className="po-meta-item">
                      <span className="po-meta-label">创建时已采购未验收入库数量</span>
                      <strong>{replenishment.inputs.incomingNotAccepted} 个</strong>
                      <span className="mini-note">由服务端按未关闭采购行计算，不接受客户端提交</span>
                    </div>
                  )}
                </div>
                {override ? (
                  <div className="po-reason" role="note" aria-label="采购覆盖原因">
                    <span>采购覆盖原因：</span>
                    <strong>{override.reason}</strong>
                    <span className="mini-note">
                      原建议 {override.originalSuggestion} 个 → 覆盖 {override.quantity} 个；{override.operatorName}（
                      {override.roleLabel}）· {formatDateTime(override.createdAt)} · 覆盖 ID {override.overrideId}
                    </span>
                  </div>
                ) : (
                  <p className="mini-note po-no-override">未发生采购数量覆盖：使用服务端补货建议数量创建。</p>
                )}
                {replenishment.inputs && (
                  <div className="po-input-strip" aria-label="补货公式输入">
                    <span>最近 {replenishment.inputs.salesWindowDays} 个完整日模拟销量 <strong>{replenishment.inputs.salesTotal}</strong> 个</span>
                    <span>日均销量 <strong>{replenishment.inputs.averageDailySales}</strong> 个/天</span>
                    <span>交期（内部模拟）<strong>{replenishment.inputs.leadTimeDays}</strong> 天</span>
                    <span>覆盖（内部模拟）<strong>{replenishment.inputs.coverageDays}</strong> 天</span>
                    <span>可卖库存（全仓）<strong>{replenishment.inputs.sellableStock}</strong> 个</span>
                    <span>已采购未验收入库 <strong>{replenishment.inputs.incomingNotAccepted}</strong> 个</span>
                    <span>目标库存 <strong>{replenishment.inputs.targetInventory}</strong> 个</span>
                  </div>
                )}
              </div>
            );
          })}
        </section>
      )}

      <section className="panel po-lines" aria-label="采购行与冻结货源">
        <div className="panel-head">
          <h2 className="panel-title">采购行与冻结货源</h2>
          <span className="panel-hint">
            货源标识、标题、供应商、单价与来源快照信息在创建时冻结；后续快照刷新不改写历史采购单；客户端不能修改单价/总额
          </span>
        </div>
        {order.lines.map((line) => (
          <article
            className="po-line-card"
            key={line.lineId}
            aria-label={`采购行 #${line.lineNo} ${line.skuCode} ${line.offerId}`}
          >
            <div className="po-line-head">
              <h3 className="po-line-title">
                <span className="pill pill-ghost">采购行 #{line.lineNo}</span>
                <span>{line.skuName}</span>
                <span className="mono">{line.skuCode}</span>
              </h3>
              <div className="po-line-head-actions">
                <DataSourceTag kind="REAL_1688_SNAPSHOT" />
                <span className="pill pill-ghost">数量来源：{line.creationQuantitySourceLabel}</span>
              </div>
            </div>

            <div className="po-line-body">
              <div className="po-line-thumb">
                <ProductImage
                  src={line.sourceSnapshot.imagePath}
                  alt={line.offerTitle}
                  cached={line.sourceSnapshot.imageCached}
                />
              </div>
              <div className="po-line-main">
                <div className="po-offer-line">
                  <Link
                    to={`/catalog/offers/${encodeURIComponent(line.offerId)}`}
                    className="mono po-offer-link"
                  >
                    货源 {line.offerId}
                  </Link>
                  <span className="meta-sep">·</span>
                  <a href={line.sourceSnapshot.sourceUrl} target="_blank" rel="noreferrer">
                    1688 原始链接
                  </a>
                  <span className="meta-sep">·</span>
                  <DataSourceTag
                    kind={line.sourceSnapshot.dataSource}
                    label={line.sourceSnapshot.dataSourceLabel}
                  />
                </div>
                <div className="offer-title po-offer-title">{line.offerTitle}</div>

                <div className="po-meta-grid">
                  <div className="po-meta-item">
                    <span className="po-meta-label">供应商（冻结）</span>
                    <strong>{line.supplierName}</strong>
                    <span className="mini-note mono">{line.supplierId}</span>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">冻结单价（来自货源快照，不可修改）</span>
                    <strong className="mono po-price">¥{line.unitPrice}</strong>
                    <span className="mini-note">列表展示价，未在详情页复核；客户端不能改写</span>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">下单数量</span>
                    <strong>{line.orderedQuantity} 个</strong>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">行金额（服务端计算）</span>
                    <strong className="mono">¥{line.lineAmount}</strong>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">起订量</span>
                    <strong>{line.moq.missing ? '平台列表未展示' : line.moq.label}</strong>
                    {line.moq.missing && (
                      <span className="mini-note">
                        原始文案：{line.moq.text ?? '—'}；采购已显式确认“列表未展示起订量”
                        （{line.moqMissingAcknowledged ? '已确认' : '未确认'}）
                      </span>
                    )}
                    <span className="mini-note">{line.moq.note}</span>
                  </div>
                  <div className="po-meta-item">
                    <span className="po-meta-label">创建数量来源</span>
                    <strong>{line.creationQuantitySourceLabel}</strong>
                    <span className="mini-note mono">{line.creationQuantitySource}</span>
                  </div>
                </div>

                <div className="po-alloc-block">
                  <h4 className="po-subtitle">仓库分配（各仓之和 = 下单数量）</h4>
                  <div className="po-alloc-grid" role="list">
                    {line.allocations.map((allocation) => (
                      <div
                        role="listitem"
                        key={allocation.warehouseId}
                        className="po-alloc-item"
                        aria-label={`${allocation.warehouseName} ${allocation.quantity} 个`}
                      >
                        <span className="po-alloc-name">{allocation.warehouseName}</span>
                        <strong>{allocation.quantity} 个</strong>
                        <span className="mini-note">
                          已声明发货 <strong>{allocation.declaredShippedQuantity}</strong> 个 · 仓配余量{' '}
                          <strong>{allocation.shippableRemainingQuantity}</strong> 个
                        </span>
                        <span className="mini-note mono">{allocation.warehouseId}</span>
                      </div>
                    ))}
                  </div>
                </div>

                <QuantityChainPanel
                  chain={line.quantityChain}
                  title={`采购行 #${line.lineNo} 独立数量口径`}
                  className="po-chain-inline"
                />

                <div className="po-snapshot">
                  <h4 className="po-subtitle">来源快照信息（创建时冻结）</h4>
                  <div className="po-snapshot-grid">
                    <span>
                      <small>快照 ID</small>
                      <code>{line.sourceSnapshot.snapshotId}</code>
                    </span>
                    <span>
                      <small>采集时间</small>
                      <code>{line.sourceSnapshot.capturedAt}</code>
                    </span>
                    <span>
                      <small>原始页</small>
                      <code>{line.sourceSnapshot.rawFile}</code>
                    </span>
                    <span>
                      <small>原始页 SHA-256</small>
                      <code className="po-hash">{line.sourceSnapshot.rawSha256}</code>
                    </span>
                    <span>
                      <small>来源频道</small>
                      <code>{line.sourceSnapshot.channelKeyword}</code>
                    </span>
                    <span>
                      <small>频道链接</small>
                      <code className="po-hash">{line.sourceSnapshot.channelUrl}</code>
                    </span>
                    <span>
                      <small>抽取方式</small>
                      <code>{line.sourceSnapshot.extraction}</code>
                    </span>
                    <span>
                      <small>平台 / 数据来源</small>
                      <code>
                        {line.sourceSnapshot.platform} · {line.sourceSnapshot.dataSource}（{line.sourceSnapshot.dataSourceLabel}）
                      </code>
                    </span>
                  </div>
                  <p className="mini-note">{line.sourceSnapshot.priceNote}</p>
                </div>

                <ul className="po-line-notes">
                  {Object.entries(line.notes).map(([key, value]) => (
                    <li key={key}>{value}</li>
                  ))}
                </ul>
              </div>
            </div>
          </article>
        ))}
      </section>

      <section className="panel po-timeline" id="purchase-order-timeline" aria-label="统一时间线">
        <div className="panel-head">
          <h2 className="panel-title">
            统一时间线（T13）
            <span className="count-chip">{timeline?.total ?? '—'} 条审计事件</span>
          </h2>
          <span className="panel-hint">
            与全局统一时间线使用同一组审计事件：以图找货及候选来源、货源确认、采购单创建、模拟下单、订单拉取与预付款、
            发货、实收、验收、上架、店铺恢复、差异创建/处理、退款到账与采购单关闭。采购、仓库、财务、老板、店铺
            只读看到同一组事实；每个事件包含操作人、角色、时间、对象、关键数量、金额依据与来源。
          </span>
        </div>
        <div className="po-timeline-body">
          <div className="overview-links overview-links-bottom">
            <Link to={`/timeline?purchaseOrderId=${encodeURIComponent(order.purchaseOrderId)}`}>
              在全局统一时间线中查看该采购单
            </Link>
          </div>
          {timelineError ? (
            <div className="po-action-error" role="alert">
              <strong>时间线读取失败（{timelineError.code}）</strong>
              <span>{timelineError.message}</span>
            </div>
          ) : !timeline ? (
            <LoadingBlock text="正在读取该采购单的统一时间线…" />
          ) : (
            <TimelineList events={timeline.items} />
          )}
        </div>
      </section>

      <section className="panel po-scope-note" aria-label="口径与边界说明">
        <h2 className="panel-title">口径与边界</h2>
        <ul className="po-order-notes">
          {Object.entries(order.notes).map(([key, value]) => (
            <li key={key}>{value}</li>
          ))}
        </ul>
      </section>
    </div>
  );
}

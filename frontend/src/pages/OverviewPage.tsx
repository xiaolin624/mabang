import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Popover } from 'antd';
import {
  AccountBookOutlined,
  ArrowRightOutlined,
  DashboardOutlined,
  FileTextOutlined,
  HistoryOutlined,
  InfoCircleOutlined,
  LockOutlined,
  ReloadOutlined,
  SendOutlined,
  ShopOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { OwnerOverview } from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * T13 老板总览：缺货/店铺状态、在途、待处理差异、供应商待退/待退款、采购单阶段摘要与统一时间线摘要。
 * 全部数值来自服务端真实业务事实（SERVER_DERIVED）；每个摘要都可下钻到 SKU、采购单、差异、店铺或时间线。
 * 只读视图，不提供任何写操作；老板与店铺为只读角色，其他角色也只读查看同一份事实。
 */
export default function OverviewPage() {
  const { operatorId, me } = useOperator();
  const [data, setData] = useState<OwnerOverview | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<OwnerOverview>('/api/overview', operatorId)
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
  }, [operatorId, reloadTick]);

  const pageHead = (
    <div className="page-head">
      <div>
        <div className="page-eyebrow">运营指挥台 · 老板总览 · 真实业务事实派生 · 只读</div>
        <h1 className="page-title">老板总览</h1>
        <p className="page-subtitle">
          缺货、店铺状态、在途、待处理差异、供应商待退/待退款与采购单阶段摘要都来自真实业务事实，并随主线进展实时变化。
          每个摘要都可下钻到对应内部 SKU、采购单、差异、店铺或统一时间线；总览是只读视图，不提供任何写操作。
        </p>
      </div>
      <div className="page-actions">
        <Button icon={<ReloadOutlined />} onClick={() => setReloadTick((tick) => tick + 1)}>
          刷新总览
        </Button>
        {data && (
          <Popover
            title="数据口径：五类数据来源"
            trigger="click"
            content={<DataSourceLegend items={data.dataSourceLegend} />}
          >
            <Button icon={<InfoCircleOutlined />}>数据口径说明</Button>
          </Popover>
        )}
      </div>
    </div>
  );

  if (error && !data) {
    return (
      <div className="page">
        {pageHead}
        <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
      </div>
    );
  }

  if (!data) {
    return (
      <div className="page">
        {pageHead}
        <LoadingBlock text="正在读取老板总览的真实业务事实…" />
      </div>
    );
  }

  const { store, inTransit, pendingDiscrepancies, pendingRefunds, purchaseOrders, timeline } = data;
  const onSale = store.status === 'ON_SALE';

  return (
    <div className="page overview-page">
      {pageHead}

      <div className="readonly-notice" role="note" aria-label="老板总览只读提示">
        <LockOutlined />
        <span>
          老板总览是只读视图：当前身份「{me?.operator.name ?? '—'}（{me?.roleLabel ?? '—'}）」只能查看；
          总览不提供下单、发货、收货、验收、上架、差异处理或退款按钮，所有权重动作仍在对应角色的工作台按权限执行。
          数据来源：{data.dataSourceLabel}（{data.dataSource}） · 生成时间 {formatDateTime(data.generatedAt)}。
        </span>
      </div>

      <div className="overview-grid">
        <section className="panel overview-card" aria-label="店铺缺货摘要">
          <div className="panel-head">
            <h2 className="panel-title">
              <ShopOutlined />
              缺货与店铺状态
              <span className="count-chip">缺货 {store.outOfStockSkuCount} 个 SKU</span>
            </h2>
            <DataSourceTag kind="INTERNAL_SIMULATION" label="内部模拟数据" />
          </div>
          <div className="overview-card-body">
            <div className="overview-status-line">
              <span className={`status-badge ${onSale ? 'on-sale' : 'out-of-stock'}`}>
                {store.statusLabel}
              </span>
              <span className="overview-status-detail">
                {onSale
                  ? `店铺已恢复可售 · 可卖库存 ${store.sellableStock} 个`
                  : `已断货 ${store.outOfStockDays} 天 · 可卖库存 ${store.sellableStock} 个`}
              </span>
            </div>
            <div className="overview-metric-row">
              <div>
                <span className="mini-note">可卖库存（全仓合计）</span>
                <strong>{store.sellableStock} 个</strong>
              </div>
              <div>
                <span className="mini-note">缺货 SKU</span>
                <strong>{store.outOfStockSkuCount} 个</strong>
              </div>
              <div>
                <span className="mini-note">在售 SKU</span>
                <strong>{store.onSaleSkuCount} 个</strong>
              </div>
            </div>
            {store.outOfStockItems.length > 0 ? (
              <ul className="overview-list" aria-label="缺货 SKU 列表">
                {store.outOfStockItems.map((item) => (
                  <li key={item.skuCode}>
                    <div className="stack-cell">
                      <span>{item.skuName}</span>
                      <span className="mini-note">
                        <code>{item.skuCode}</code> · 已断货 {item.outOfStockDays} 天 · 可卖库存{' '}
                        {item.sellableStock} 个 · 仅统计上架可卖
                      </span>
                    </div>
                    <div className="overview-links">
                      <Link to={item.drillPath}>查看店铺</Link>
                      <Link to={item.skuPath}>查看 SKU</Link>
                    </div>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="mini-note" role="note">当前没有缺货 SKU；店铺由全仓上架可卖库存派生状态。</p>
            )}
            <div className="overview-links overview-links-bottom">
              <Link className="overview-more" to={store.drillPath}>
                进入店铺库存页 <ArrowRightOutlined />
              </Link>
            </div>
            <p className="mini-note">{store.statusNote}</p>
            <p className="mini-note">{store.outOfStockNote}</p>
          </div>
        </section>

        <section className="panel overview-card" aria-label="在途摘要">
          <div className="panel-head">
            <h2 className="panel-title">
              <SendOutlined />
              在途库存
              <span className="count-chip">在途 {inTransit.totalQuantity} 个</span>
            </h2>
            <span className="panel-hint">{inTransit.orderCount} 张采购单 · {inTransit.batchCount} 个批次</span>
          </div>
          <div className="overview-card-body">
            <div className="overview-big-number">
              <strong>{inTransit.totalQuantity}</strong>
              <span>个在途（供应商已声明发货、仓库尚未实收）</span>
            </div>
            {inTransit.items.length > 0 ? (
              <ul className="overview-list" aria-label="在途批次列表">
                {inTransit.items.map((item) => (
                  <li key={`${item.purchaseOrderId}-${item.shipmentBatchId}`}>
                    <div className="stack-cell">
                      <span>
                        <code>{item.shipmentBatchId}</code> · {item.warehouseName} · {item.skuCode} ·{' '}
                        <strong>{item.inTransitQuantity} 个在途</strong>
                      </span>
                      <span className="mini-note">
                        采购单 {item.purchaseOrderId}（{item.stageLabel}）· 声明发货{' '}
                        {item.supplierDeclaredQuantity} 个 · 已实收 {item.warehouseReceivedQuantity} 个
                      </span>
                    </div>
                    <div className="overview-links">
                      <Link to={item.drillPath}>下钻到批次</Link>
                      <Link to={item.purchaseOrderPath}>查看采购单</Link>
                      <Link to={`/catalog/skus/${encodeURIComponent(item.skuCode)}`}>查看 SKU</Link>
                    </div>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="mini-note" role="note">当前没有在途库存：供应商声明发货量已全部被仓库实收，或尚未发货。</p>
            )}
            <p className="mini-note">{inTransit.note}</p>
          </div>
        </section>

        <section className="panel overview-card" aria-label="待处理差异摘要">
          <div className="panel-head">
            <h2 className="panel-title">
              <WarningOutlined />
              待处理差异
              <span className="count-chip">
                {pendingDiscrepancies.count} 条 · {pendingDiscrepancies.totalQuantity} 个
              </span>
            </h2>
            <span className="panel-hint">差异金额合计 ¥{pendingDiscrepancies.totalAmount}</span>
          </div>
          <div className="overview-card-body">
            <div className="overview-big-number">
              <strong>¥{pendingDiscrepancies.totalAmount}</strong>
              <span>{pendingDiscrepancies.count} 条待处理，尚未形成供应商待退</span>
            </div>
            {pendingDiscrepancies.items.length > 0 ? (
              <ul className="overview-list" aria-label="待处理差异列表">
                {pendingDiscrepancies.items.map((item) => (
                  <li key={item.discrepancyId}>
                    <div className="stack-cell">
                      <span>
                        <code>{item.discrepancyId}</code> · {item.typeLabel} {item.quantity} 个 ·{' '}
                        <strong>¥{item.amount}</strong>
                      </span>
                      <span className="mini-note">
                        采购单 {item.purchaseOrderId} · {item.skuCode} · {item.statusLabel} · {item.amountBasis}
                      </span>
                    </div>
                    <div className="overview-links">
                      <Link to={item.drillPath}>下钻到差异</Link>
                      <Link to={item.purchaseOrderPath}>查看采购单</Link>
                      <Link to={`/catalog/skus/${encodeURIComponent(item.skuCode)}`}>查看 SKU</Link>
                    </div>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="mini-note" role="note">当前没有待处理差异；验收残次与未发差异均已处理。</p>
            )}
            <div className="overview-links overview-links-bottom">
              <Link to={`/timeline?objectType=DISCREPANCY_ITEM`}>
                按差异对象查看时间线 <ArrowRightOutlined />
              </Link>
            </div>
            <p className="mini-note">{pendingDiscrepancies.note}</p>
          </div>
        </section>

        <section className="panel overview-card" aria-label="待退款摘要">
          <div className="panel-head">
            <h2 className="panel-title">
              <AccountBookOutlined />
              供应商待退 / 待退款
              <span className="count-chip">
                待退余额 ¥{pendingRefunds.outstandingAmount}
              </span>
            </h2>
            <span className="panel-hint">
              已处理差异 ¥{pendingRefunds.processedRefundAmount} · 已到账 ¥{pendingRefunds.refundArrivedAmount}
            </span>
          </div>
          <div className="overview-card-body">
            <div className="overview-big-number">
              <strong>¥{pendingRefunds.outstandingAmount}</strong>
              <span>
                {pendingRefunds.outstandingQuantity} 个待退款 · 涉及 {pendingRefunds.orderCount} 张采购单
              </span>
            </div>
            {pendingRefunds.items.length > 0 ? (
              <ul className="overview-list" aria-label="待退款采购单列表">
                {pendingRefunds.items.map((item) => (
                  <li key={item.purchaseOrderId}>
                    <div className="stack-cell">
                      <span>
                        采购单 <code>{item.purchaseOrderId}</code> · {item.supplierName}
                      </span>
                      <span className="mini-note">
                        待退余额 <strong>¥{item.outstandingAmount}</strong>（{item.outstandingQuantity} 个）·
                        已处理差异 ¥{item.processedRefundAmount} · 已到账 ¥{item.refundArrivedAmount}（
                        {item.refundArrivedQuantity} 个）· {item.refundStatusLabel}
                      </span>
                    </div>
                    <div className="overview-links">
                      <Link to={item.drillPath}>查看采购单对账</Link>
                      <Link to={item.financePath}>进入财务对账</Link>
                    </div>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="mini-note" role="note">
                当前没有待退款余额；退款到账由财务确认，为模拟财务记录。
              </p>
            )}
            <div className="overview-links overview-links-bottom">
              <Link to="/finance" className="overview-more">
                进入财务对账页 <ArrowRightOutlined />
              </Link>
            </div>
            <p className="mini-note">{pendingRefunds.note}</p>
          </div>
        </section>
      </div>

      <section className="panel" aria-label="采购单阶段摘要">
        <div className="panel-head">
          <h2 className="panel-title">
            <FileTextOutlined />
            采购单阶段摘要
            <span className="count-chip">{purchaseOrders.totalOrders} 张采购单</span>
          </h2>
          <span className="panel-hint">
            未关闭 {purchaseOrders.openOrders} 张 · 已关闭 {purchaseOrders.closedOrders} 张 · 下单合计{' '}
            {purchaseOrders.totalQuantity} 个 · 冻结总金额 ¥{purchaseOrders.totalAmount}
          </span>
        </div>
        <div className="overview-stage-grid" aria-label="采购单阶段桶">
          {purchaseOrders.stages.map((stage) => (
            <Link
              key={stage.stageCode}
              className="overview-stage-bucket"
              to={stage.drillPath}
              aria-label={`阶段 ${stage.stageLabel} ${stage.orderCount} 张 ${stage.totalQuantity} 个 ¥${stage.totalAmount}`}
            >
              <span className="overview-stage-label">{stage.stageLabel}</span>
              <strong className="overview-stage-count">{stage.orderCount} 张</strong>
              <span className="mini-note">
                {stage.totalQuantity} 个 · ¥{stage.totalAmount}
              </span>
              <span className="mini-note mono">{stage.stageCode}</span>
            </Link>
          ))}
        </div>

        {purchaseOrders.orders.length > 0 ? (
          <div className="overview-order-list" role="list" aria-label="采购单摘要列表">
            {purchaseOrders.orders.map((order) => (
              <article
                key={order.purchaseOrderId}
                role="listitem"
                className="overview-order-card"
                aria-label={`采购单 ${order.purchaseOrderId} ${order.stageLabel}`}
              >
                <div className="overview-order-head">
                  <div className="stack-cell">
                    <Link className="mono overview-order-link" to={order.drillPath}>
                      {order.purchaseOrderId}
                    </Link>
                    <span className="mini-note">
                      {order.supplierName} · {order.skuCodes.join('、')} · 创建 {formatDateTime(order.createdAt)}
                    </span>
                  </div>
                  <div className="overview-links">
                    <span className={order.closed ? 'pill pill-ok' : 'pill pill-amber'}>
                      {order.stageLabel}
                    </span>
                    <Link to={order.drillPath}>查看采购单详情</Link>
                    <Link to={`/purchase-orders/${encodeURIComponent(order.purchaseOrderId)}#purchase-order-timeline`}>
                      查看采购单时间线
                    </Link>
                  </div>
                </div>
                <div className="overview-order-facts" role="list" aria-label={`采购单 ${order.purchaseOrderId} 关键金额与数量`}>
                  <span role="listitem">总金额 <strong className="mono">¥{order.totalAmount}</strong></span>
                  <span role="listitem">下单 <strong>{order.totalQuantity}</strong> 个</span>
                  <span role="listitem">平台已付 <strong>{order.platformPaidQuantity}</strong> 个</span>
                  <span role="listitem">供应商声明发货 <strong>{order.supplierDeclaredShippedQuantity}</strong> 个</span>
                  <span role="listitem">在途 <strong>{order.inTransitQuantity}</strong> 个</span>
                  <span role="listitem">仓库实收 <strong>{order.warehouseReceivedQuantity}</strong> 个</span>
                  <span role="listitem">验收合格 <strong>{order.acceptedQualifiedQuantity}</strong> 个</span>
                  <span role="listitem">上架可卖 <strong>{order.listedSellableQuantity}</strong> 个</span>
                  <span role="listitem">残次 <strong>{order.defectiveQuantity}</strong> 个</span>
                  <span role="listitem">已取消未发 <strong>{order.cancelledUnshippedQuantity}</strong> 个</span>
                  <span role="listitem">已结算 <strong>{order.settledQuantity}</strong> 个</span>
                  <span role="listitem">待处理差异 <strong>{order.pendingDiscrepancyCount}</strong> 条</span>
                  <span role="listitem">已验收成本 <strong className="mono">¥{order.acceptedCost}</strong></span>
                  <span role="listitem">供应商待退 <strong className="mono">¥{order.supplierPendingRefund}</strong></span>
                  <span role="listitem">已退款到账 <strong className="mono">¥{order.refundArrivedAmount}</strong></span>
                  <span role="listitem">待退余额 <strong className="mono">¥{order.supplierRefundOutstandingAmount}</strong></span>
                </div>
              </article>
            ))}
          </div>
        ) : (
          <p className="mini-note overview-empty" role="note">
            尚未创建采购单；采购需先在供应商比较页人工确认货源，再创建采购单。总览会随采购单从待模拟下单到已关闭逐步变化。
          </p>
        )}
        <p className="mini-note overview-section-note">{purchaseOrders.note}</p>
      </section>

      <section className="panel" aria-label="统一时间线摘要">
        <div className="panel-head">
          <h2 className="panel-title">
            <HistoryOutlined />
            统一时间线
            <span className="count-chip">{timeline.eventCount} 条审计事件</span>
          </h2>
          <span className="panel-hint">
            {timeline.latestOccurredAt ? `最新事件 ${formatDateTime(timeline.latestOccurredAt)}` : '尚无审计事件'}
          </span>
        </div>
        <div className="overview-timeline-summary">
          <p>
            采购、仓库、财务、老板和店铺读取同一张审计事件表中的同一组事件；采购单详情内时间线与全局时间线展示同一组事实，
            可按角色与对象过滤但不隐藏核心事实。每个事件包含操作人、角色、时间、对象、关键数量、金额依据与来源。
          </p>
          <div className="overview-links">
            <Link className="overview-more" to={timeline.drillPath}>
              进入全局统一时间线 <ArrowRightOutlined />
            </Link>
            {purchaseOrders.orders.map((order) => (
              <Link
                key={order.purchaseOrderId}
                to={`/purchase-orders/${encodeURIComponent(order.purchaseOrderId)}#purchase-order-timeline`}
              >
                采购单 {order.purchaseOrderId} 时间线
              </Link>
            ))}
          </div>
          <p className="mini-note">{timeline.note}</p>
        </div>
      </section>

      <section className="panel" aria-label="总览口径与边界说明">
        <div className="panel-head">
          <h2 className="panel-title">
            <DashboardOutlined />
            口径与边界
          </h2>
          <span className="panel-hint">真实 1688 快照、内部模拟数据、模拟平台动作与 AI 建议分别标识</span>
        </div>
        <ul className="po-order-notes">
          {Object.entries(data.notes).map(([key, value]) => (
            <li key={key}>{value}</li>
          ))}
        </ul>
      </section>
    </div>
  );
}

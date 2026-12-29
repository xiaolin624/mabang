import { useEffect, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { Button, Popover } from 'antd';
import {
  ArrowLeftOutlined,
  InfoCircleOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { PurchaseOrderDetail } from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { QuantityChainPanel } from '../components/QuantityChain';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * T5 采购单详情：采购单头、冻结货源的采购行、仓库分配、补货建议/覆盖依据与独立数量口径。
 * 当前阶段由服务端派生为“待模拟下单”；数量链中未发生的口径显示 0，不显示虚假的已发/已收/已验/可卖进度。
 */
export default function PurchaseOrderDetailPage() {
  const { purchaseOrderId } = useParams<{ purchaseOrderId: string }>();
  const location = useLocation();
  const { operatorId } = useOperator();
  const [order, setOrder] = useState<PurchaseOrderDetail | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);
  const createdMessage =
    (location.state as { createdMessage?: string } | null)?.createdMessage ?? null;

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

  const pageHead = (
    <div className="page-head">
      <div>
        <div className="page-eyebrow">采购单详情 · 独立数量链 · 冻结货源与来源快照</div>
        <h1 className="page-title">采购单 {purchaseOrderId}</h1>
        <p className="page-subtitle">
          采购单只对应一个供应商；下单量、平台已付量、供应商声明发货量、在途、仓库实收、验收合格、上架可卖、残次、
          已取消未发与已结算各自独立。阶段是从事实派生的显示摘要，不是覆盖数量的唯一状态。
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

  return (
    <div className="page">
      {pageHead}

      {createdMessage && (
        <div className="po-success" role="status">
          {createdMessage}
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

      <QuantityChainPanel chain={order.quantityChain} title="采购单独立数量口径" />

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

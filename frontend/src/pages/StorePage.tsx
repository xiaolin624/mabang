import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  ArrowRightOutlined,
  HistoryOutlined,
  SafetyCertificateOutlined,
  ShopOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { StoreOverview } from '../api/types';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * 店铺只读页：主推杯子的真实商品图与来源、模拟销量历史、断货天数与由全仓可卖库存派生的可卖库存。
 * 店铺不下单、不占用库存、不拣货、不发运；销量与库存明确标注为内部模拟数据。
 */
export default function StorePage() {
  const { operatorId } = useOperator();
  const [data, setData] = useState<StoreOverview | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<StoreOverview>('/api/store/overview', operatorId)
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
        <h1 className="page-title">店铺库存</h1>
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
        <LoadingBlock text="正在读取模拟店铺与可卖库存…" />
      </div>
    );
  }

  const { store, product, inventory, sales, recoveryEvents } = data;
  const onSale = inventory.status === 'ON_SALE';
  const maxQuantity = Math.max(1, ...sales.history.map((day) => day.quantity));

  return (
    <div className="page">
      {pageHead}

      <div className="detail-grid">
        <section className="panel detail-media store-product" aria-label="主推商品">
          <div className="hero-media">
            <ProductImage
              className="hero-image"
              src={product.imagePath}
              alt={product.skuName}
              cached={product.imageCached}
            />
          </div>
          <div className="product-tags store-product-tags">
            {product.isMainSku && <span className="pill pill-amber">主推 SKU</span>}
            <DataSourceTag kind="INTERNAL_CATALOG" />
            <DataSourceTag kind={product.dataSource} label={product.dataSourceLabel} />
          </div>
          <h2 className="store-product-title">
            <Link to={`/catalog/skus/${product.skuCode}`}>{product.skuName}</Link>
          </h2>
          <div className="product-meta">
            <span className="mono">{product.skuCode}</span>
            <span className="meta-sep">·</span>
            <span>
              主货源 <span className="mono">{product.primaryOfferId}</span>
            </span>
          </div>
          <div className="media-source">
            <span className="mini-note">{product.offerTitle}</span>
            <span className="supplier-name">{product.supplierName}</span>
            <a href={product.sourceUrl} target="_blank" rel="noopener noreferrer">
              打开 1688 原始货源页
            </a>
            <Link className="row-open" to={`/catalog/offers/${product.primaryOfferId}`}>
              查看货源详情 <ArrowRightOutlined />
            </Link>
          </div>
        </section>

        <section className="panel" aria-label="店铺库存状态">
          <div className="panel-head">
            <h2 className="panel-title">
              <ShopOutlined />
              店铺状态与可卖库存
            </h2>
            <DataSourceTag kind={inventory.dataSource} label={inventory.dataSourceLabel} />
          </div>
          <div className="store-status-body">
            <div className="store-status-main">
              <span className={`status-badge ${onSale ? 'on-sale' : 'out-of-stock'}`}>
                {inventory.statusLabel}
              </span>
              {onSale ? (
                <span className="store-status-caption">
                  店铺已恢复可售 · 可卖库存 {inventory.sellableStock} 个
                </span>
              ) : (
                <span className="store-stockout-days">
                  已断货 {inventory.outOfStockDays} 天
                </span>
              )}
            </div>
            <div className="store-metric">
              <div className="store-metric-label">可卖库存（全仓合计）</div>
              <div className="store-metric-value">
                {inventory.sellableStock}
                <small> 个</small>
              </div>
              <div className="store-warehouses">
                {inventory.warehouses.map((warehouse) => (
                  <span className="store-warehouse-chip" key={warehouse.warehouseId}>
                    {warehouse.warehouseName}
                    <strong>{warehouse.sellableQuantity} 个</strong>
                  </span>
                ))}
              </div>
            </div>
          </div>
        </section>
      </div>

      <section className="panel" aria-label="模拟销量历史">
        <div className="panel-head">
          <h2 className="panel-title">
            <HistoryOutlined />
            模拟销量历史
            <span className="count-chip">最近 {sales.windowDays} 个完整日</span>
          </h2>
          <div className="legend-line">
            <DataSourceTag kind={sales.dataSource} label={sales.dataSourceLabel} />
            <span className="panel-hint">
              {sales.fromDate} 至 {sales.toDate} · 不含当日
            </span>
          </div>
        </div>
        <div className="sales-summary">
          <div className="sales-summary-item">
            <span className="sales-summary-label">{sales.windowDays} 天总销量</span>
            <span>
              <strong>{sales.total}</strong>
              <small>个</small>
            </span>
          </div>
          <div className="sales-summary-item">
            <span className="sales-summary-label">日均销量</span>
            <span>
              <strong>{sales.averageDailySales}</strong>
              <small>个 / 天</small>
            </span>
          </div>
        </div>
        <ol className="sales-days" aria-label={`最近 ${sales.windowDays} 个完整日模拟销量`}>
          {sales.history.map((day) => {
            const barHeight = day.quantity === 0
              ? 5
              : Math.max(12, Math.round((day.quantity / maxQuantity) * 100));
            return (
              <li className="sales-day" key={day.date}>
                <span className="sales-date">{day.date}</span>
                <span className="sales-bar-track" aria-hidden="true">
                  <span
                    className={`sales-bar ${day.quantity === 0 ? 'zero' : ''}`}
                    style={{ height: `${barHeight}%` }}
                  />
                </span>
                <span className="sales-qty">{day.quantity} 个</span>
                <span className="mini-note">{day.dataSourceLabel}</span>
              </li>
            );
          })}
        </ol>
      </section>

      <section className="panel" aria-label="店铺库存恢复事件">
        <div className="panel-head">
          <h2 className="panel-title">
            <SafetyCertificateOutlined />
            店铺库存恢复事件
            <span className="count-chip">{recoveryEvents.length} 条</span>
          </h2>
          <DataSourceTag kind={store.dataSource} label={store.dataSourceLabel} />
        </div>
        {recoveryEvents.length === 0 ? (
          <div className="empty-state">
            <div className="empty-title">暂无恢复事件</div>
            <div className="empty-note">暂无恢复事件。</div>
          </div>
        ) : (
          <div className="recovery-list">
            {recoveryEvents.map((event) => (
              <article className="recovery-item" key={event.eventId}>
                <div className="recovery-head">
                  <span className="pill pill-amber">{event.eventLabel}</span>
                  <span>{formatDateTime(event.occurredAt)}</span>
                  <DataSourceTag kind={event.dataSource} label={event.dataSourceLabel} />
                </div>
                <div className="recovery-body">
                  <strong>可卖库存 {event.sellableQuantity} 个</strong>
                </div>
              </article>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}

import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Breadcrumb, Button } from 'antd';
import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  ExportOutlined,
  InfoCircleOutlined,
  ShopOutlined,
  SwapOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { Offer, SkuDetail } from '../api/types';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';

/**
 * 内部 SKU 详情：展示该 SKU 关联的全部真实 1688 货源及来源证据，人工核对每个货源的列表价与起订量口径。
 */
export default function SkuDetailPage() {
  const { skuCode } = useParams<{ skuCode: string }>();
  const { operatorId } = useOperator();
  const [detail, setDetail] = useState<SkuDetail | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    if (!operatorId || !skuCode) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    setDetail(null);
    apiGet<SkuDetail>(`/api/catalog/skus/${encodeURIComponent(skuCode)}`, operatorId)
      .then((data) => {
        if (!cancelled) {
          setDetail(data);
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
  }, [operatorId, skuCode, reloadTick]);

  if (error) {
    return (
      <div className="page">
        <Breadcrumb
          items={[
            { title: <Link to="/catalog">商品与货源</Link> },
            { title: skuCode ?? 'SKU' },
          ]}
        />
        <ErrorBlock
          error={error}
          onRetry={() => setReloadTick((tick) => tick + 1)}
          extra={<Button type="primary" href="/catalog">返回货源目录</Button>}
        />
      </div>
    );
  }

  if (!detail) {
    return (
      <div className="page">
        <Breadcrumb
          items={[
            { title: <Link to="/catalog">商品与货源</Link> },
            { title: skuCode ?? 'SKU' },
          ]}
        />
        <LoadingBlock text="正在读取内部 SKU 与关联货源…" />
      </div>
    );
  }

  const { sku, offers, notes } = detail;
  const primaryOffer = offers.find((offer) => offer.offerId === sku.primaryOfferId) ?? offers[0];

  const renderOffer = (offer: Offer) => (
    <article
      key={offer.offerId}
      className={`offer-card ${offer.bindingPrimary ? 'primary' : ''}`}
      aria-label={`货源 ${offer.offerId}`}
    >
      <div className="offer-thumb">
        <ProductImage compact src={offer.imagePath} alt={offer.title} cached={offer.imageCached} />
      </div>

      <div className="offer-main">
        <div className="offer-tags">
          {offer.bindingPrimary && <span className="pill pill-amber">主货源</span>}
          {!offer.activeForNewPurchase && <span className="pill pill-amber">已停用 · 不可用于新采购</span>}
          <DataSourceTag kind={offer.dataSource} label={offer.dataSourceLabel} />
          <span className="pill pill-ghost">1688 SEO 频道「{offer.channel.keyword}」</span>
        </div>
        <h3 className="offer-title">{offer.title}</h3>
        <div className="offer-supplier">
          <ShopOutlined />
          <span>{offer.supplier.name}</span>
          <span className="meta-sep">·</span>
          <span className={offer.supplier.yearsOnPlatformMissing ? 'years-missing' : 'years-value'}>
            平台年限：{offer.supplier.yearsOnPlatformDisplay}
          </span>
        </div>
        {offer.serviceTags.length > 0 && (
          <div className="service-tags">
            {offer.serviceTags.map((tag) => (
              <span className="service-tag" key={tag}>{tag}</span>
            ))}
          </div>
        )}
        <div className="offer-actions">
          <Link className="text-link" to={`/catalog/offers/${offer.offerId}`}>
            查看货源详情 <ArrowRightOutlined />
          </Link>
          <a className="external-link" href={offer.url} target="_blank" rel="noopener noreferrer">
            1688 原始链接 <ExportOutlined />
          </a>
          <span className="offer-id mono">平台商品 ID {offer.offerId}</span>
        </div>
      </div>

      <div className="offer-side">
        <div className="offer-fact">
          <span className="fact-label">列表展示价</span>
          <div className="offer-price">
            <span className="cny">¥</span>{offer.listPrice ?? '—'}
            <span className="offer-currency">{offer.currency}</span>
          </div>
          <span className="fact-note">未在详情页复核</span>
        </div>
        <div className="offer-fact">
          <span className="fact-label">起订量</span>
          {offer.moqMissing ? (
            <>
              <span className="moq-missing">
                <WarningOutlined /> {offer.moqLabel}
              </span>
              <span className="fact-note">原文：{offer.moqText ?? '未展示'}</span>
            </>
          ) : (
            <>
              <span className="offer-moq">{offer.moqLabel}</span>
              <span className="fact-note">1688 列表卡片口径</span>
            </>
          )}
        </div>
      </div>
    </article>
  );

  return (
    <div className="page">
      <Breadcrumb
        className="page-crumbs"
        items={[
          { title: <Link to="/catalog">商品与货源</Link> },
          { title: sku.skuCode },
        ]}
      />

      <div className="detail-nav">
        <Button icon={<ArrowLeftOutlined />} onClick={() => window.history.back()}>
          返回上一页
        </Button>
        <Link to={`/sourcing?sku=${encodeURIComponent(sku.skuCode)}`} className="text-link">
          <SwapOutlined /> 供应商比较与确认货源
        </Link>
        <Link to="/catalog" className="text-link">返回货源目录</Link>
      </div>

      <section className="panel sku-hero">
        <div className="sku-hero-media">
          {primaryOffer && (
            <ProductImage
              src={primaryOffer.imagePath}
              alt={primaryOffer.title}
              cached={primaryOffer.imageCached}
              className="sku-hero-image"
            />
          )}
        </div>
        <div className="sku-hero-info">
          <div className="hero-tags">
            {sku.isMainSku && <span className="pill pill-amber">主推 SKU</span>}
            <DataSourceTag kind={sku.dataSource} label={sku.dataSourceLabel} />
            <span className="pill pill-ghost">内部分类 · {sku.category}</span>
          </div>
          <h1 className="sku-title">{sku.name}</h1>
          <div className="sku-code-line">
            <span className="mono">{sku.skuCode}</span>
            <span className="meta-sep">·</span>
            <span>关联 {sku.offerCount} 个真实 1688 货源</span>
            <span className="meta-sep">·</span>
            <span>主货源 <span className="mono">{sku.primaryOfferId}</span></span>
          </div>
          {sku.isMainSku ? (
            <div className="hero-callout">
              4 个相似的 316 不锈钢吸管保温杯货源归入此主内部 SKU。演示中选中的主货源是
              <span className="mono"> 962583634459</span>（列表价 ¥13.80，50 个起订，供应商永康市璟航工贸有限公司）；
              其余 3 个货源保留为可比较的真实候选。
            </div>
          ) : (
            <div className="hero-callout hero-callout-quiet">
              此内部 SKU 由 1 条真实 1688 货源形成。内部 SKU 与分类为本系统整理的目录主数据，货源字段来自真实 1688 快照。
            </div>
          )}
          <div className="hero-legend">
            <DataSourceTag kind="REAL_1688_SNAPSHOT" />
            <span>价格与起订量为列表展示口径，未在详情页复核；缺失起订量显示“平台列表未展示”。</span>
          </div>
        </div>
      </section>

      <section className="panel offers-panel">
        <div className="panel-head">
          <h2 className="panel-title">
            关联的 1688 货源
            <span className="count-chip">{offers.length} 个货源</span>
          </h2>
          <span className="panel-hint">按快照采集顺序展示；主货源标记为「主货源」</span>
        </div>
        <div className="offer-list">
          {offers.length > 0
            ? offers.map(renderOffer)
            : (
              <div className="empty-state">
                <div className="empty-title">该内部 SKU 暂未绑定 1688 货源</div>
                <div className="empty-note">T1 目录种子中的每个内部 SKU 至少关联一条真实货源。</div>
              </div>
            )}
        </div>
      </section>

      <section className="panel notes-panel">
        <div className="panel-head">
          <h2 className="panel-title"><InfoCircleOutlined /> 数据口径说明</h2>
        </div>
        <dl className="notes-list">
          <div><dt>内部 SKU</dt><dd>{notes.sku}</dd></div>
          <div><dt>分类</dt><dd>{notes.category}</dd></div>
          <div><dt>价格</dt><dd>{notes.price}</dd></div>
          <div><dt>起订量</dt><dd>{notes.moq}</dd></div>
        </dl>
      </section>
    </div>
  );
}

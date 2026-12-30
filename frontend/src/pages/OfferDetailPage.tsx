import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Alert, Breadcrumb, Button } from 'antd';
import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  ExportOutlined,
  FileSearchOutlined,
  InfoCircleOutlined,
  LockOutlined,
  PlusOutlined,
  ShopOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { OfferDetail, SkuCreationResult } from '../api/types';
import { CreateSkuFromOfferModal } from '../components/CreateSkuFromOfferModal';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * 1688 货源详情：真实来源链接、采集时间、列表价格口径、起订量与原始采集证据。
 */
export default function OfferDetailPage() {
  const { offerId } = useParams<{ offerId: string }>();
  const { me, operatorId } = useOperator();
  const [detail, setDetail] = useState<OfferDetail | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const [createdSku, setCreatedSku] = useState<SkuCreationResult | null>(null);

  useEffect(() => {
    if (!operatorId || !offerId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    setDetail(null);
    apiGet<OfferDetail>(`/api/catalog/offers/${encodeURIComponent(offerId)}`, operatorId)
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
  }, [operatorId, offerId, reloadTick]);

  if (error) {
    return (
      <div className="page">
        <Breadcrumb
          items={[
            { title: <Link to="/catalog">商品与货源</Link> },
            { title: `货源 ${offerId ?? ''}` },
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
            { title: `货源 ${offerId ?? ''}` },
          ]}
        />
        <LoadingBlock text="正在读取货源与采集证据…" />
      </div>
    );
  }

  const { offer, snapshot } = detail;
  const canCreateSku = me?.permissions.includes('SKU_CREATE_FROM_OFFER') === true;

  return (
    <div className="page">
      <Breadcrumb
        className="page-crumbs"
        items={[
          { title: <Link to="/catalog">商品与货源</Link> },
          offer.skuCode
            ? { title: <Link to={`/catalog/skus/${offer.skuCode}`}>{offer.skuCode}</Link> }
            : { title: '未绑定' },
          { title: `货源 ${offer.offerId}` },
        ]}
      />

      <div className="detail-nav">
        <Button icon={<ArrowLeftOutlined />} onClick={() => window.history.back()}>
          返回上一页
        </Button>
        {offer.skuCode && (
          <Link to={`/catalog/skus/${offer.skuCode}`} className="text-link">
            查看所属内部 SKU
          </Link>
        )}
      </div>

      <div className="detail-grid">
        <section className="panel detail-media" aria-label="商品图片">
          <div className="hero-media">
            <ProductImage
              src={offer.imagePath}
              alt={offer.title}
              cached={offer.imageCached}
              className="hero-image"
            />
          </div>
          <div className="media-caption">
            {offer.imageCached
              ? '本地缓存真实商品图 · 来自 1688 快照记录的原始图片 URL'
              : '源图不可用 · 未使用替代图冒充真实图片'}
          </div>
          <div className="media-source">
            <span className="fact-label">原始图片 URL</span>
            <a href={offer.sourceImageUrl} target="_blank" rel="noopener noreferrer" title={offer.sourceImageUrl}>
              {offer.sourceImageUrl}
            </a>
          </div>
        </section>

        <section className="panel detail-info" aria-label="货源信息">
          <div className="hero-tags">
            <DataSourceTag kind={offer.dataSource} label={offer.dataSourceLabel} />
            {offer.bindingPrimary && <span className="pill pill-amber">主货源</span>}
            {!offer.activeForNewPurchase && <span className="pill pill-amber">已停用 · 不可用于新采购</span>}
            <span className="pill pill-ghost">平台商品 ID · <span className="mono">{offer.offerId}</span></span>
          </div>

          <h1 className="offer-detail-title">{offer.title}</h1>
          {!offer.activeForNewPurchase && (
            <div className="inline-warning" role="status">
              <WarningOutlined /> 该货源不在最近一次导入的快照中，已标记为不可用于新采购（仅停用，不删除）；
              历史采购单冻结值、绑定关系与基线来源证据保留。
            </div>
          )}

          <div className="detail-facts">
            <div className="fact-tile fact-tile-price">
              <span className="fact-tile-label">1688 列表展示价</span>
              <div className="big-price">
                <span className="cny">¥</span>{offer.listPrice ?? '—'}
                <span className="currency">{offer.currency}</span>
              </div>
              <span className="fact-tile-note">{offer.priceNote}</span>
            </div>
            <div className="fact-tile fact-tile-moq">
              <span className="fact-tile-label">起订量（1688 列表卡片）</span>
              {offer.moqMissing ? (
                <>
                  <div className="big-missing">
                    <WarningOutlined /> {offer.moqLabel}
                  </div>
                  <span className="raw-moq">原始文案：{offer.moqText ?? '未展示'}</span>
                  <span className="fact-tile-note">{offer.moqNote}</span>
                </>
              ) : (
                <>
                  <div className="big-moq">{offer.moqLabel}</div>
                  <span className="fact-tile-note">来自 1688 列表卡片；未在详情页复核，起订量单位以原始文案为准。</span>
                </>
              )}
            </div>
          </div>

          <div className="supplier-panel">
            <div className="supplier-block">
              <span className="fact-label">供应商</span>
              <div className="supplier-name-lg">
                <ShopOutlined /> {offer.supplier.name}
              </div>
            </div>
            <div className="years-block">
              <span className="fact-label">平台年限</span>
              <div className={offer.supplier.yearsOnPlatformMissing ? 'years-missing' : 'years-value'}>
                {offer.supplier.yearsOnPlatformDisplay}
              </div>
              {offer.supplier.yearsOnPlatformMissing && (
                <span className="fact-tile-note">快照未展示平台年限，保持为空，不做推断。</span>
              )}
            </div>
          </div>

          {offer.serviceTags.length > 0 && (
            <div className="detail-services">
              <span className="fact-label">服务标签（1688 列表卡片）</span>
              <div className="service-tags">
                {offer.serviceTags.map((tag) => (
                  <span className="service-tag" key={tag}>{tag}</span>
                ))}
              </div>
            </div>
          )}

          <div className="binding-panel">
            <span className="fact-label">所属内部 SKU</span>
            {offer.skuCode ? (
              <Link to={`/catalog/skus/${offer.skuCode}`} className="binding-link">
                <span className="mono">{offer.skuCode}</span> · {offer.skuName}
              </Link>
            ) : (
              <span className="mini-note">未绑定内部 SKU</span>
            )}
            <span className="mini-note">
              内部归类：{offer.skuCategory ?? '—'}（{offer.bindingPrimary ? '主货源' : '关联货源'}；内部目录主数据）
            </span>
          </div>

          <div className="detail-actions">
            <Button
              type="primary"
              icon={<ExportOutlined />}
              href={offer.url}
              target="_blank"
              rel="noopener noreferrer"
            >
              打开 1688 原始货源页
            </Button>
            <span className="action-note">另开浏览器标签访问真实来源，需自行联网；目录页面本身不访问 1688。</span>
          </div>
        </section>
      </div>

      <section className="panel create-sku-entry-panel" aria-label="从真实货源创建内部 SKU">
        <div className="create-sku-entry-main">
          <div className="create-sku-entry-copy">
            <h2 className="panel-title"><PlusOutlined /> 从这条真实 1688 货源创建内部 SKU</h2>
            <p className="panel-hint">
              没有可靠内部 SKU 匹配时，采购可人工从此真实货源创建新的内部 SKU 并绑定为主货源；
              原货源的标题、来源链接、图片、价格、起订量与供应商完整保留，不修改原始货源，也不由 AI 自动完成。
            </p>
          </div>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            disabled={!canCreateSku}
            onClick={() => setCreateOpen(true)}
          >
            从此真实货源创建新的内部 SKU
          </Button>
        </div>
        {!canCreateSku && (
          <div className="readonly-notice" role="note" aria-label="只读或无权提示">
            <LockOutlined />
            <span>
              只有采购可以从此货源创建内部 SKU；当前角色「{me?.roleLabel}」
              {me?.readOnly ? '为只读角色，' : ''}无权操作。
            </span>
          </div>
        )}
        {createdSku && (
          <Alert
            className="create-sku-created-alert"
            type="success"
            showIcon
            message={`已创建内部 SKU ${createdSku.skuCode}`}
            description={
              <div className="create-sku-links">
                <span>{createdSku.message}</span>
                <Link to={`/catalog/skus/${encodeURIComponent(createdSku.skuCode)}`} className="text-link">
                  查看新内部 SKU <ArrowRightOutlined />
                </Link>
                <Link to={`/sourcing?sku=${encodeURIComponent(createdSku.skuCode)}`} className="text-link">
                  查看供应商比较与确认货源 <ArrowRightOutlined />
                </Link>
              </div>
            }
          />
        )}
      </section>

      <div className="evidence-grid">
        <section className="panel evidence-card">
          <div className="panel-head">
            <h2 className="panel-title"><FileSearchOutlined /> 采集证据</h2>
            <DataSourceTag kind="REAL_1688_SNAPSHOT" />
          </div>
          <dl className="kv-list">
            <div>
              <dt>数据来源</dt>
              <dd>1688 公开 SEO 频道页 · 真实列表快照</dd>
            </div>
            <div>
              <dt>快照 ID</dt>
              <dd className="mono">{offer.provenance.snapshotId}</dd>
            </div>
            <div>
              <dt>采集时间（Asia/Shanghai）</dt>
              <dd>{formatDateTime(offer.provenance.capturedAt)}</dd>
            </div>
            <div>
              <dt>采集频道</dt>
              <dd>
                <a href={offer.channel.url} target="_blank" rel="noopener noreferrer">
                  1688 SEO 频道「{offer.channel.keyword}」原始频道页 <ExportOutlined />
                </a>
              </dd>
            </div>
            <div>
              <dt>原始货源链接</dt>
              <dd>
                <a href={offer.url} target="_blank" rel="noopener noreferrer">{offer.url}</a>
              </dd>
            </div>
            <div>
              <dt>原始采集页</dt>
              <dd><code className="hash">{offer.provenance.rawFile}</code></dd>
            </div>
            <div>
              <dt>原始页 SHA-256</dt>
              <dd><code className="hash">{offer.provenance.rawSha256}</code></dd>
            </div>
            <div>
              <dt>抽取方式</dt>
              <dd>{offer.provenance.extraction}</dd>
            </div>
          </dl>
        </section>

        <section className="panel evidence-card">
          <div className="panel-head">
            <h2 className="panel-title"><InfoCircleOutlined /> 快照口径说明</h2>
          </div>
          <ul className="caveat-list">
            {snapshot.caveats.map((caveat) => (
              <li key={caveat}>{caveat}</li>
            ))}
          </ul>
          <div className="price-explain">
            <strong>列表展示价 ≠ 阶梯价、成交价或当前有效报价</strong>
            <p>{offer.priceNote}</p>
          </div>
        </section>
      </div>

      <CreateSkuFromOfferModal
        open={createOpen}
        offer={offer}
        operatorId={operatorId}
        onCancel={() => setCreateOpen(false)}
        onCreated={(result) => setCreatedSku(result)}
      />
    </div>
  );
}

import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Input, Popover, Select, Table, Tooltip } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  ArrowRightOutlined,
  DatabaseOutlined,
  FileSearchOutlined,
  InfoCircleOutlined,
  ReloadOutlined,
  SearchOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { CatalogSummary, SkuListItem, SkuPage } from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

const PAGE_SIZES = ['10', '20', '50'];

/**
 * 真实货源目录：120 条真实 1688 货源形成的 117 个内部 SKU，支持关键词、内部归类、采集频道筛选与分页。
 */
export default function CatalogPage() {
  const { operatorId } = useOperator();

  const [summary, setSummary] = useState<CatalogSummary | null>(null);
  const [summaryError, setSummaryError] = useState<ApiRequestError | null>(null);

  const [list, setList] = useState<SkuPage | null>(null);
  const [listError, setListError] = useState<ApiRequestError | null>(null);
  const [loading, setLoading] = useState(true);

  const [keywordInput, setKeywordInput] = useState('');
  const [appliedKeyword, setAppliedKeyword] = useState('');
  const [category, setCategory] = useState<string | undefined>(undefined);
  const [source, setSource] = useState<string | undefined>(undefined);
  const [page, setPage] = useState(1);
  const [size, setSize] = useState(20);
  const [refreshTick, setRefreshTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setSummaryError(null);
    apiGet<CatalogSummary>('/api/catalog/summary', operatorId)
      .then((data) => {
        if (!cancelled) {
          setSummary(data);
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setSummaryError(asApiError(error));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, refreshTick]);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setLoading(true);
    apiGet<SkuPage>('/api/catalog/skus', operatorId, {
      keyword: appliedKeyword || undefined,
      category,
      source,
      page,
      size,
    })
      .then((data) => {
        if (!cancelled) {
          setList(data);
          setListError(null);
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setListError(asApiError(error));
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, appliedKeyword, category, source, page, size, refreshTick]);

  const applySearch = () => {
    setPage(1);
    setAppliedKeyword(keywordInput.trim());
  };

  const resetFilters = () => {
    setKeywordInput('');
    setAppliedKeyword('');
    setCategory(undefined);
    setSource(undefined);
    setPage(1);
  };

  const retry = () => {
    setRefreshTick((tick) => tick + 1);
  };

  const counts = summary?.counts;
  const hasActiveFilter = Boolean(appliedKeyword || category || source);

  const columns: ColumnsType<SkuListItem> = [
    {
      title: '商品 / 内部 SKU',
      key: 'product',
      width: 350,
      render: (_, item) => (
        <div className="product-cell">
          <div className="product-thumb">
            <ProductImage
              compact
              src={item.primaryOffer?.imagePath}
              alt={item.name}
              cached={Boolean(item.primaryOffer?.imageCached)}
            />
          </div>
          <div className="product-info">
            <div className="product-tags">
              {item.isMainSku && <span className="pill pill-amber">主推 SKU</span>}
              <DataSourceTag kind={item.dataSource} label={item.dataSourceLabel} />
            </div>
            <Link className="sku-link" to={`/catalog/skus/${item.skuCode}`}>
              {item.name}
            </Link>
            <div className="product-meta">
              <span className="mono">{item.skuCode}</span>
              <span className="meta-sep">·</span>
              <span>{item.offerCount} 个真实货源</span>
              {item.isMainSku && <span className="pill pill-ghost">4 杯同款归并</span>}
            </div>
          </div>
        </div>
      ),
    },
    {
      title: '内部分类',
      key: 'category',
      width: 108,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="category-value">{item.category}</span>
          <span className="mini-note">内部整理</span>
        </div>
      ),
    },
    {
      title: '主货源列表价',
      key: 'price',
      width: 156,
      render: (_, item) => (
        <div className="stack-cell">
          <div className="price-line">
            <span className="cny">¥</span>
            <strong>{item.primaryOffer?.listPrice ?? '—'}</strong>
          </div>
          <Tooltip title={item.primaryOffer?.priceNote}>
            <span className="mini-note mini-note-strong">列表展示价 · 未在详情页复核</span>
          </Tooltip>
          <DataSourceTag kind={item.primaryOffer?.dataSource ?? 'REAL_1688_SNAPSHOT'} />
        </div>
      ),
    },
    {
      title: '起订量（列表口径）',
      key: 'moq',
      width: 172,
      render: (_, item) => {
        const offer = item.primaryOffer;
        if (!offer) {
          return <span className="mini-note">—</span>;
        }
        if (offer.moqMissing) {
          return (
            <div className="stack-cell">
              <span className="moq-missing">
                <WarningOutlined /> {offer.moqLabel}
              </span>
              <span className="moq-raw">原文：{offer.moqText ?? '未展示'}</span>
            </div>
          );
        }
        return (
          <div className="stack-cell">
            <span className="moq-value">{offer.moqLabel}</span>
            <span className="mini-note">列表卡片口径</span>
          </div>
        );
      },
    },
    {
      title: '供应商 / 平台年限',
      key: 'supplier',
      width: 206,
      render: (_, item) => {
        const supplier = item.primaryOffer?.supplier;
        return (
          <div className="stack-cell">
            <span className="supplier-name">{supplier?.name ?? '—'}</span>
            <span className={`mini-note ${supplier?.yearsOnPlatformMissing ? 'mini-note-warn' : ''}`}>
              平台年限：{supplier?.yearsOnPlatformDisplay ?? '平台列表未展示'}
            </span>
          </div>
        );
      },
    },
    {
      title: '',
      key: 'open',
      width: 108,
      render: (_, item) => (
        <Link className="row-open" to={`/catalog/skus/${item.skuCode}`}>
          查看 SKU <ArrowRightOutlined />
        </Link>
      ),
    },
  ];

  if (listError && !list) {
    return (
      <ErrorBlock
        error={listError}
        onRetry={retry}
        extra={<Button href="/catalog">重新打开目录</Button>}
      />
    );
  }

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">商品与货源 · T1</div>
          <h1 className="page-title">真实货源目录</h1>
          <p className="page-subtitle">
            由 {counts?.offers ?? '—'} 条真实 1688 货源形成的 {counts?.internalSkus ?? '—'} 个内部 SKU。
            价格、起订量与采集证据来自仓库内的本地快照；
            分类为本系统内部整理字段，不冒充 1688 分类。
          </p>
        </div>
        <div className="page-actions">
          <Popover
            trigger="click"
            placement="bottomRight"
            title="数据口径：五类数据来源"
            content={<DataSourceLegend items={summary?.dataSourceLegend ?? []} />}
          >
            <Button icon={<InfoCircleOutlined />}>数据口径说明</Button>
          </Popover>
        </div>
      </div>

      <section className="metric-rail" aria-label="目录概览">
        <div className="metric">
          <div className="metric-label">真实 1688 货源</div>
          <div className="metric-value ok">{counts?.offers ?? '—'}</div>
          <div className="metric-sub">
            {summary ? `${formatDateTime(summary.snapshot.capturedAt)} 采集 · 列表展示口径` : '列表展示口径'}
          </div>
        </div>
        <div className="metric">
          <div className="metric-label">内部 SKU</div>
          <div className="metric-value">{counts?.internalSkus ?? '—'}</div>
          <div className="metric-sub">含 1 个主推 SKU（{counts?.mainSkuOffers ?? '—'} 个货源）</div>
        </div>
        <div className="metric">
          <div className="metric-label">起订量未展示</div>
          <div className="metric-value accent">{counts?.missingMoqOffers ?? '—'}</div>
          <div className="metric-sub">保留原始文案，不推定数字</div>
        </div>
        <div className="metric">
          <div className="metric-label">商品图本地缓存</div>
          <div className={`metric-value ${counts && counts.missingImages > 0 ? 'accent' : 'ok'}`}>
            {counts ? counts.cachedImages : '—'}
            <small>/ {counts?.offers ?? '—'}</small>
          </div>
          <div className="metric-sub">
            {counts && counts.missingImages > 0
              ? `${counts.missingImages} 张商品图未本地缓存（含刷新后失效），页面明确标注未缓存`
              : '全部真实商品图已缓存到本地'}
          </div>
        </div>
        <div className="metric">
          <div className="metric-label">原始采集页</div>
          <div className="metric-value">{summary?.sources.length ?? '—'}</div>
          <div className="metric-sub">原始 HTML 与 SHA-256 随仓库留存</div>
        </div>
      </section>

      {summaryError && (
        <div className="inline-warning" role="alert">
          <WarningOutlined /> 概览与来源证据读取失败：{summaryError.message}
          <Button size="small" type="link" onClick={retry}>重试</Button>
        </div>
      )}

      <section className="panel catalog-panel">
        <div className="panel-head">
          <h2 className="panel-title">
            <DatabaseOutlined />
            货源目录
            <span className="count-chip">{list?.total ?? '—'} 个内部 SKU</span>
          </h2>
          <span className="panel-hint">
            共 {list?.total ?? 0} 个内部 SKU · 第 {list?.page ?? 1} / {Math.max(1, list?.totalPages ?? 1)} 页
          </span>
        </div>

        <div className="filter-bar" role="search" aria-label="目录筛选">
          <Input
            className="search-input"
            allowClear
            size="middle"
            prefix={<SearchOutlined />}
            placeholder="搜索 SKU、货源标题、供应商或平台商品 ID"
            aria-label="关键词搜索"
            value={keywordInput}
            onChange={(event) => setKeywordInput(event.target.value)}
            onPressEnter={applySearch}
          />
          <Button type="primary" onClick={applySearch}>
            查询
          </Button>
          <Select
            className="select-cat"
            allowClear
            placeholder="全部分类"
            aria-label="分类筛选"
            value={category}
            onChange={(value) => {
              setCategory(value);
              setPage(1);
            }}
            options={(summary?.facets.categories ?? []).map((facet) => ({
              value: facet.value,
              label: `${facet.value}（${facet.count}）`,
            }))}
          />
          <Select
            className="select-source"
            allowClear
            placeholder="全部来源频道"
            aria-label="来源筛选"
            value={source}
            onChange={(value) => {
              setSource(value);
              setPage(1);
            }}
            options={(summary?.facets.sources ?? []).map((facet) => ({
              value: facet.value,
              label: `${facet.label} · ${facet.skuCount} 个 SKU`,
            }))}
          />
          <Button icon={<ReloadOutlined />} onClick={resetFilters} disabled={!hasActiveFilter && !keywordInput}>
            重置
          </Button>
          <span className="filter-note">
            价格与起订量均为 1688 列表展示口径，未在详情页复核；缺失起订量显示“平台列表未展示”。
          </span>
        </div>

        {!list ? (
          <LoadingBlock />
        ) : (
          <Table<SkuListItem>
            className="catalog-table"
            rowKey="skuCode"
            columns={columns}
            dataSource={list.items}
            loading={loading}
            scroll={{ x: 1050 }}
            pagination={{
              current: list.page,
              pageSize: size,
              total: list.total,
              showSizeChanger: true,
              pageSizeOptions: PAGE_SIZES,
              showTotal: (total, range) => `${range[0]}-${range[1]} / 共 ${total} 个`,
              onChange: (nextPage, nextSize) => {
                if (nextSize !== size) {
                  setSize(nextSize);
                  setPage(1);
                } else {
                  setPage(nextPage);
                }
              },
            }}
            locale={{
              emptyText: (
                <div className="empty-state">
                  <div className="empty-title">没有符合条件的内部 SKU</div>
                  <div className="empty-note">可调整关键词、分类或来源筛选后重试。</div>
                  <Button onClick={resetFilters} icon={<ReloadOutlined />}>清空筛选</Button>
                </div>
              ),
            }}
          />
        )}
      </section>

      <section className="panel evidence-panel">
        <div className="panel-head">
          <h2 className="panel-title">
            <FileSearchOutlined />
            数据来源与采集证据
          </h2>
          <div className="legend-line">
            <DataSourceTag kind="REAL_1688_SNAPSHOT" />
            <span className="panel-hint">原始采集页与快照随仓库保留；页面运行时不访问 1688</span>
          </div>
        </div>
        {summary ? (
          <div className="evidence-body">
            <div className="evidence-snapshot">
              <div className="evidence-kv">
                <span>快照 ID</span>
                <strong className="mono">{summary.snapshot.snapshotId}</strong>
              </div>
              <div className="evidence-kv">
                <span>采集时间（Asia/Shanghai）</span>
                <strong>{formatDateTime(summary.snapshot.capturedAt)}</strong>
              </div>
              <div className="evidence-kv">
                <span>来源类型</span>
                <strong>1688 公开 SEO 频道页 · 未登录、未绕过验证码</strong>
              </div>
              <div className="evidence-kv">
                <span>数据口径</span>
                <strong>列表展示价与起订量，未在详情页二次核验</strong>
              </div>
            </div>

            <ul className="caveat-list">
              {summary.snapshot.caveats.map((caveat) => (
                <li key={caveat}>{caveat}</li>
              ))}
            </ul>

            <div className="source-grid">
              {summary.sources.map((sourceItem) => (
                <div className="source-card" key={sourceItem.file}>
                  <div className="source-card-head">
                    <span className="pill pill-amber">原始采集页 · {sourceItem.channelKeyword}</span>
                    <span className="source-count">
                      解析 {sourceItem.parsedCount} / {sourceItem.cardCount} 张卡片
                      {sourceItem.duplicateCount > 0 ? `，去重 ${sourceItem.duplicateCount}` : ''}
                    </span>
                  </div>
                  <div className="source-row">
                    <span>频道页</span>
                    <a href={sourceItem.channelUrl} target="_blank" rel="noopener noreferrer">
                      {sourceItem.channelUrl}
                    </a>
                  </div>
                  <div className="source-row">
                    <span>原始页文件</span>
                    <code>{sourceItem.file}</code>
                  </div>
                  <div className="source-row">
                    <span>采集时间</span>
                    <span>{formatDateTime(sourceItem.capturedAt)}</span>
                  </div>
                  <div className="source-row">
                    <span>原始页 SHA-256</span>
                    <code className="hash">{sourceItem.sha256}</code>
                  </div>
                  {sourceItem.note && <div className="source-note">{sourceItem.note}</div>}
                </div>
              ))}
            </div>
          </div>
        ) : (
          <div className="evidence-loading">
            {summaryError ? <span>无法读取来源证据。</span> : <LoadingBlock text="正在读取快照来源证据…" />}
          </div>
        )}
      </section>
    </div>
  );
}

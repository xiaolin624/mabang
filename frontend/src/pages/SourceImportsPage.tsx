import { useEffect, useState } from 'react';
import { Alert, Table, Tooltip } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  ClockCircleOutlined,
  DatabaseOutlined,
  FileSearchOutlined,
  HistoryOutlined,
  InfoCircleOutlined,
  LockOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type {
  CatalogSummary,
  SnapshotImportChange,
  SnapshotImportList,
  SnapshotImportRecord,
} from '../api/types';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

const CHANGE_TYPE_LABELS: Record<string, string> = {
  ADDED: '新增',
  UPDATED: '更新',
  DEACTIVATED: '停用',
};

const FIELD_LABELS: Record<string, string> = {
  title: '标题',
  sourceUrl: '来源链接',
  imageUrl: '图片来源',
  listPrice: '列表价',
  currency: '币种',
  moqText: '起订量原文',
  moqQuantity: '起订量',
  moqUnit: '起订量单位',
  supplierName: '供应商',
  supplierYearsOnPlatform: '平台年限',
  serviceTags: '服务标签',
  channelKeyword: '来源频道',
  channelUrl: '来源频道链接',
  activeForNewPurchase: '重新启用',
};

function formatChangeValue(value: unknown): string {
  if (value === null || value === undefined) {
    return '—';
  }
  if (Array.isArray(value)) {
    return value.length > 0 ? value.map((item) => String(item)).join('、') : '无';
  }
  if (typeof value === 'object') {
    return JSON.stringify(value);
  }
  return String(value);
}

function ChangeDetail({ change }: { change: SnapshotImportChange }) {
  const fields = change.changedFields ? Object.entries(change.changedFields) : [];
  return (
    <div className="stack-cell" style={{ gap: 4 }}>
      <div>
        <span className={`pill ${change.changeType === 'DEACTIVATED' ? 'pill-amber' : 'pill-ghost'}`}>
          {CHANGE_TYPE_LABELS[change.changeType] ?? change.changeType}
        </span>{' '}
        <span className="mono">{change.offerId}</span>
        {change.title ? <span> · {change.title}</span> : null}
      </div>
      {fields.length > 0 && (
        <div className="mini-note">
          {fields.map(([field, detail]) => (
            <div key={field}>
              {FIELD_LABELS[field] ?? field}：{formatChangeValue(detail?.before)} →{' '}
              {formatChangeValue(detail?.after)}
            </div>
          ))}
        </div>
      )}
      {change.summary && <div className="mini-note">{change.summary}</div>}
    </div>
  );
}

/**
 * T14 只读来源与导入记录页：展示当前快照版本、来源证据、导入时间、货源总数与变更摘要。
 * 页面不提供任何导入、上传、修改或停用动作；快照导入只由独立的受控运维/演示入口执行。
 */
export default function SourceImportsPage() {
  const { operatorId } = useOperator();
  const [summary, setSummary] = useState<CatalogSummary | null>(null);
  const [imports, setImports] = useState<SnapshotImportList | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [loading, setLoading] = useState(true);
  const [tick, setTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    Promise.all([
      apiGet<SnapshotImportList>('/api/catalog/snapshot-imports', operatorId),
      apiGet<CatalogSummary>('/api/catalog/summary', operatorId),
    ])
      .then(([importData, summaryData]) => {
        if (!cancelled) {
          setImports(importData);
          setSummary(summaryData);
        }
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setError(asApiError(requestError));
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
  }, [operatorId, tick]);

  const columns: ColumnsType<SnapshotImportRecord> = [
    {
      title: '快照版本',
      dataIndex: 'snapshotId',
      key: 'snapshotId',
      width: 260,
      render: (value: string, record) => (
        <div className="stack-cell">
          <span className="mono">{value}</span>
          <div className="product-tags">
            {value === imports?.currentSnapshotId && <span className="pill pill-amber">当前快照</span>}
            <DataSourceTag kind="REAL_1688_SNAPSHOT" />
          </div>
          <span className="mini-note">采集时间：{formatDateTime(record.snapshotCapturedAt)}</span>
        </div>
      ),
    },
    {
      title: '导入时间 / 导入身份',
      key: 'importedAt',
      width: 190,
      render: (_, record) => (
        <div className="stack-cell">
          <span>{formatDateTime(record.importedAt)}</span>
          <span className="mini-note">
            {record.importedByName}（{record.importedById}，非业务角色）
          </span>
        </div>
      ),
    },
    {
      title: '导入来源',
      key: 'source',
      width: 200,
      render: (_, record) => (
        <div className="stack-cell">
          <code style={{ wordBreak: 'break-all' }}>{record.sourceName}</code>
          <Tooltip title={`内容 SHA-256：${record.contentSha256}`}>
            <span className="mini-note">内容哈希 {record.contentSha256.slice(0, 12)}…</span>
          </Tooltip>
        </div>
      ),
    },
    {
      title: '货源总数',
      key: 'totals',
      width: 130,
      render: (_, record) => (
        <div className="stack-cell">
          <span>
            快照内 <strong>{record.offersInSnapshot}</strong> 条
          </span>
          <span className="mini-note">导入后目录共 {record.totalOffersAfter} 条</span>
        </div>
      ),
    },
    {
      title: '变更摘要',
      key: 'changeSummary',
      width: 260,
      render: (_, record) => (
        <div className="stack-cell">
          <div className="product-tags">
            <span className="pill pill-ghost">新增 {record.addedCount}</span>
            <span className="pill pill-ghost">更新 {record.updatedCount}</span>
            <span className="pill pill-amber">停用 {record.deactivatedCount}</span>
            <span className="pill pill-ghost">未变 {record.unchangedCount}</span>
          </div>
          <span className="mini-note">
            {record.changes.length > 0
              ? `展开查看 ${record.changes.length} 条变更明细`
              : '基线种子：无刷新变更'}
          </span>
        </div>
      ),
    },
  ];

  if (error && !imports) {
    return (
      <div className="page">
        <ErrorBlock error={error} onRetry={() => setTick((value) => value + 1)} />
      </div>
    );
  }

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">数据来源 · T14 真实快照刷新</div>
          <h1 className="page-title">来源与导入记录</h1>
          <p className="page-subtitle">
            真实 1688 快照版本、原始来源证据与每次快照刷新的只读记录。刷新按平台商品标识幂等新增或更新货源；
            新快照中缺失的货源只标记为不可用于新采购，不删除；已有采购单冻结的标题、供应商、来源、数量与单价不因刷新变化。
          </p>
        </div>
      </div>

      <Alert
        type="info"
        showIcon
        icon={<LockOutlined />}
        message="只读页面 · 导入是独立的演示/运维能力"
        description="本页不提供导入、上传或修改动作，也不向采购、仓库、财务、店铺或老板暴露任何流程导入入口。快照导入由受控的运维/演示入口执行（请求头 X-Ops-Token，审计身份 DEMO_OPS，不属于五个业务角色），不新增第六个业务角色；不进行真实 1688 抓取、登录或绕过验证码。"
        style={{ marginBottom: 16 }}
      />

      <section className="metric-rail" aria-label="当前快照概览">
        <div className="metric">
          <div className="metric-label">当前快照版本</div>
          <div className="metric-value" style={{ fontSize: 18, wordBreak: 'break-all' }}>
            {imports?.currentSnapshotId ?? '—'}
          </div>
          <div className="metric-sub">最近一次成功导入的快照</div>
        </div>
        <div className="metric">
          <div className="metric-label">当前目录货源总数</div>
          <div className="metric-value ok">{summary?.counts.offers ?? '—'}</div>
          <div className="metric-sub">含新快照中缺失而停用的保留货源</div>
        </div>
        <div className="metric">
          <div className="metric-label">快照内货源总数</div>
          <div className="metric-value">{summary?.snapshot.offerCount ?? '—'}</div>
          <div className="metric-sub">
            采集 {summary ? formatDateTime(summary.snapshot.capturedAt) : '—'}
          </div>
        </div>
        <div className="metric">
          <div className="metric-label">导入记录</div>
          <div className="metric-value">{imports?.total ?? '—'}</div>
          <div className="metric-sub">含 V3 基线种子导入</div>
        </div>
        <div className="metric">
          <div className="metric-label">本地缓存商品图</div>
          <div className={`metric-value ${summary && summary.counts.missingImages > 0 ? 'accent' : 'ok'}`}>
            {summary?.counts.cachedImages ?? '—'}
            <small>/ {summary?.counts.offers ?? '—'}</small>
          </div>
          <div className="metric-sub">未缓存/不可用图片不使用替代图</div>
        </div>
      </section>

      <section className="panel">
        <div className="panel-head">
          <h2 className="panel-title">
            <HistoryOutlined />
            快照导入记录
            <span className="count-chip">{imports?.total ?? '—'} 次</span>
          </h2>
          <span className="panel-hint">只读 · 按导入顺序倒序 · 快照版本不可覆盖</span>
        </div>
        {imports ? (
          <Table<SnapshotImportRecord>
            rowKey="importId"
            columns={columns}
            dataSource={imports.items}
            pagination={false}
            scroll={{ x: 1100 }}
            expandable={{
              rowExpandable: () => true,
              expandedRowRender: (record) => (
                <div className="stack-cell" style={{ gap: 8 }}>
                  {record.note && (
                    <div className="inline-note">
                      <InfoCircleOutlined /> {record.note}
                    </div>
                  )}
                  {record.changes.length > 0 ? (
                    <div className="stack-cell" style={{ gap: 8 }}>
                      {record.changes.map((change, index) => (
                        <ChangeDetail key={`${record.importId}-${change.offerId}-${index}`} change={change} />
                      ))}
                    </div>
                  ) : (
                    <div className="mini-note">
                      本次导入没有新增、更新或停用货源（基线种子记录或快照内容未变化）。
                    </div>
                  )}
                </div>
              ),
            }}
            locale={{
              emptyText: (
                <div className="empty-state">
                  <div className="empty-title">尚无快照导入记录</div>
                  <div className="empty-note">初始演示库应包含一条基线种子记录。</div>
                </div>
              ),
            }}
          />
        ) : (
          <LoadingBlock text="正在读取快照导入记录…" />
        )}
      </section>

      <section className="panel evidence-panel">
        <div className="panel-head">
          <h2 className="panel-title">
            <FileSearchOutlined />
            当前快照与来源证据
          </h2>
          <span className="panel-hint">真实 1688 快照 · 原始采集页与 SHA-256 随仓库保留</span>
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
                <strong>{summary.snapshot.sourceKind}</strong>
              </div>
              <div className="evidence-kv">
                <span>货源总数</span>
                <strong>{summary.snapshot.offerCount} 条</strong>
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
          <LoadingBlock text="正在读取当前快照来源证据…" />
        )}
      </section>

      {loading && (
        <div className="mini-note" role="status" aria-live="polite">
          <ClockCircleOutlined /> 正在刷新只读记录…
        </div>
      )}
      <div className="panel-hint" style={{ marginTop: 8 }}>
        <DatabaseOutlined /> 来源证据与导入记录只读；导入入口位于独立的受控运维/演示能力，不在业务导航或业务角色权限中。
      </div>
    </div>
  );
}

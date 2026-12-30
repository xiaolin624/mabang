import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert, Button, Spin, Upload } from 'antd';
import {
  ArrowRightOutlined,
  CameraOutlined,
  CheckCircleOutlined,
  CloudUploadOutlined,
  ExperimentOutlined,
  ExportOutlined,
  PlusOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
  ShopOutlined,
  ThunderboltOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiGet, apiPostMultipart, asApiError, type ApiRequestError } from '../api/client';
import type {
  AiOfferCandidate,
  AiSearchResult,
  AiSkuCandidate,
  AiStatus,
  Offer,
  SkuCreationResult,
} from '../api/types';
import { CreateSkuFromOfferModal } from '../components/CreateSkuFromOfferModal';
import { DataSourceTag } from '../components/DataSourceTag';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

type Phase = 'idle' | 'uploading' | 'done' | 'error';

function score(value: number): string {
  return value.toFixed(4);
}

function threshold(value: number): string {
  return value.toFixed(2);
}

function formatBytes(bytes: number): string {
  if (bytes >= 1024 * 1024) {
    return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  }
  if (bytes >= 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`;
  }
  return `${bytes} B`;
}

/**
 * 本地 AI 以图找货：采购上传商品照片，返回最多 Top-5 内部 SKU 与 Top-5 真实 1688 货源候选。
 * 页面只展示 AI 候选、证据与人工确认提示，不自动创建内部 SKU、采购单、库存或财务记录。
 */
export default function AiImageSearchPage() {
  const { me, operatorId } = useOperator();
  const canSearch = me?.role === 'PURCHASER';
  const [status, setStatus] = useState<AiStatus | null>(null);
  const [statusError, setStatusError] = useState<ApiRequestError | null>(null);
  const [statusTick, setStatusTick] = useState(0);
  const [phase, setPhase] = useState<Phase>('idle');
  const [phaseText, setPhaseText] = useState('等待上传图片');
  const [selectedFileName, setSelectedFileName] = useState<string | null>(null);
  const [previewFile, setPreviewFile] = useState<File | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [result, setResult] = useState<AiSearchResult | null>(null);
  const [searchError, setSearchError] = useState<ApiRequestError | null>(null);
  const [createOffer, setCreateOffer] = useState<Offer | null>(null);
  const [createdSku, setCreatedSku] = useState<SkuCreationResult | null>(null);
  const requestSeq = useRef(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setStatusError(null);
    apiGet<AiStatus>('/api/ai/status', operatorId)
      .then((data) => {
        if (!cancelled) {
          setStatus(data);
        }
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setStatusError(asApiError(requestError));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, statusTick]);

  // 切换演示身份后清空上一次检索结果，避免把采购的结果误展示给其他角色。
  useEffect(() => {
    requestSeq.current += 1;
    setResult(null);
    setSearchError(null);
    setPhase('idle');
    setPhaseText('等待上传图片');
    setSelectedFileName(null);
    setPreviewFile(null);
    setCreateOffer(null);
    setCreatedSku(null);
  }, [me?.operator.id]);

  useEffect(() => {
    if (!previewFile) {
      setPreviewUrl(null);
      return undefined;
    }
    const url = URL.createObjectURL(previewFile);
    setPreviewUrl(url);
    return () => {
      URL.revokeObjectURL(url);
    };
  }, [previewFile]);

  const handleFile = async (file: File) => {
    if (!canSearch || !operatorId || !status?.available) {
      return;
    }
    const seq = requestSeq.current + 1;
    requestSeq.current = seq;
    setSelectedFileName(file.name || 'upload');
    setPreviewFile(file);
    setResult(null);
    setSearchError(null);
    setPhase('uploading');
    setPhaseText('上传与识别中…');
    try {
      const data = await apiPostMultipart<AiSearchResult>('/api/ai/image-search', operatorId, file, 'image');
      if (seq !== requestSeq.current) {
        return;
      }
      setResult(data);
      setPhase('done');
      setPhaseText('识别完成');
      // 索引状态可能刚在首次检索时构建完成，刷新状态面板。
      setStatusTick((tick) => tick + 1);
    } catch (error) {
      if (seq !== requestSeq.current) {
        return;
      }
      setSearchError(asApiError(error));
      setPhase('error');
      setPhaseText('识别失败');
    }
  };

  const renderSku = (candidate: AiSkuCandidate) => (
    <article
      key={candidate.skuCode}
      className={`ai-candidate-card ai-sku-card ${candidate.reliable ? 'reliable' : 'unreliable'}`}
      aria-label={`内部 SKU 候选 #${candidate.rank} ${candidate.skuCode}`}
    >
      <div className="ai-card-rank">#{candidate.rank}</div>
      <div className="ai-card-main">
        <div className="ai-card-tags">
          {candidate.isMainSku && <span className="pill pill-amber">主推 SKU</span>}
          <span className={`pill ${candidate.reliable ? 'pill-ok' : 'pill-unreliable'}`}>
            {candidate.reliabilityLabel}
          </span>
          <DataSourceTag kind={candidate.dataSource} label={candidate.dataSourceLabel} />
          <DataSourceTag kind="AI_SUGGESTION" />
          <span className="pill pill-ghost">内部分类 · {candidate.category}</span>
        </div>
        <h3 className="ai-card-title">
          <Link to={`/catalog/skus/${encodeURIComponent(candidate.skuCode)}`}>{candidate.name}</Link>
        </h3>
        <div className="ai-card-meta">
          <span className="mono">{candidate.skuCode}</span>
          <span className="meta-sep">·</span>
          <span>
            最佳命中货源{' '}
            <Link to={`/catalog/offers/${encodeURIComponent(candidate.evidence.bestOfferId)}`} className="mono">
              {candidate.evidence.bestOfferId}
            </Link>
          </span>
          <span className="meta-sep">·</span>
          <span>最佳相似分 {score(candidate.evidence.bestOfferScore)}</span>
        </div>
        <div className="ai-evidence-note">{candidate.evidence.note}</div>
        <div className="ai-member-list" aria-label={`${candidate.skuCode} 成员货源证据`}>
          {candidate.evidence.memberOffers.map((member) => (
            <div className="ai-member-row" key={member.offerId}>
              <Link to={`/catalog/offers/${encodeURIComponent(member.offerId)}`} className="mono">
                {member.offerId}
              </Link>
              <span>相似分 {score(member.score)}</span>
              <span className={member.reliable ? 'ok-text' : 'muted-text'}>{member.reliabilityLabel}</span>
              <span>
                pHash <span className="mono">{member.phash}</span> · 距离 {member.phashDistance}
                {member.nearDuplicate ? ' · 近重复' : ''}
              </span>
              <a href={member.url} target="_blank" rel="noopener noreferrer" className="external-link">
                1688 原始链接 <ExportOutlined />
              </a>
            </div>
          ))}
        </div>
      </div>
      <div className="ai-card-score">
        <span className="ai-score-label">余弦相似分</span>
        <strong className="ai-score-value">{score(candidate.score)}</strong>
        <span className="ai-score-threshold">阈值 {threshold(candidate.evidence.threshold)}</span>
      </div>
    </article>
  );

  const renderOffer = (candidate: AiOfferCandidate) => {
    const { offer, evidence } = candidate;
    return (
      <article
        key={offer.offerId}
        className={`ai-candidate-card ai-offer-card ${candidate.reliable ? 'reliable' : 'unreliable'}`}
        aria-label={`1688 货源候选 #${candidate.rank} ${offer.offerId}`}
      >
        <div className="ai-card-rank">#{candidate.rank}</div>
        <div className="ai-offer-thumb">
          <ProductImage compact src={offer.imagePath} alt={offer.title} cached={offer.imageCached} />
        </div>
        <div className="ai-card-main">
          <div className="ai-card-tags">
            <span className={`pill ${candidate.reliable ? 'pill-ok' : 'pill-unreliable'}`}>
              {candidate.reliabilityLabel}
            </span>
            <DataSourceTag kind={offer.dataSource} label={offer.dataSourceLabel} />
            <DataSourceTag kind="AI_SUGGESTION" />
            <span className="pill pill-ghost">
              平台商品 ID · <span className="mono">{offer.offerId}</span>
            </span>
            {evidence.matchedSkuCode && (
              <span className="pill pill-ghost">
                绑定内部 SKU{' '}
                <Link to={`/catalog/skus/${encodeURIComponent(evidence.matchedSkuCode)}`}>
                  {evidence.matchedSkuCode}
                </Link>
                {evidence.bestOfferForSku ? ' · 该 SKU 最佳命中' : ''}
              </span>
            )}
          </div>
          <h3 className="ai-card-title">
            <Link to={`/catalog/offers/${encodeURIComponent(offer.offerId)}`}>{offer.title}</Link>
          </h3>
          <div className="ai-card-meta">
            <ShopOutlined />
            <span>{offer.supplier.name}</span>
            <span className="meta-sep">·</span>
            <span>平台年限：{offer.supplier.yearsOnPlatformDisplay}</span>
            <span className="meta-sep">·</span>
            <span>来源频道「{offer.channel.keyword}」</span>
          </div>
          <div className="ai-offer-facts">
            <div className="ai-offer-fact">
              <span className="fact-label">1688 列表展示价</span>
              <div className="ai-offer-price">
                <span className="cny">¥</span>
                {offer.listPrice ?? '—'}
                <span className="offer-currency">{offer.currency}</span>
              </div>
            </div>
            <div className="ai-offer-fact">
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
                </>
              )}
            </div>
          </div>
          <div className="ai-evidence-box">
            <span>
              <strong>相似依据</strong>：余弦相似分 {score(evidence.cosineSimilarity)}（阈值{' '}
              {threshold(evidence.threshold)}，{evidence.metric}）
            </span>
            <span>
              <strong>pHash</strong> <span className="mono">{evidence.phash}</span> · 距离{' '}
              {evidence.phashDistance} / 64 ·{' '}
              {evidence.nearDuplicate ? '近重复信号' : '非近重复'}（阈值 ≤{' '}
              {evidence.nearDuplicateThreshold} 视为近重复；仅作辅助证据）
            </span>
            <span>
              <strong>真实来源</strong>：快照 <span className="mono">{offer.provenance.snapshotId}</span> · 采集{' '}
              {formatDateTime(offer.provenance.capturedAt)} · 原始页{' '}
              <span className="mono">{offer.provenance.rawFile}</span>
            </span>
          </div>
          <div className="ai-offer-actions">
            <Link to={`/catalog/offers/${encodeURIComponent(offer.offerId)}`} className="text-link">
              查看货源详情 <ArrowRightOutlined />
            </Link>
            <a href={offer.url} target="_blank" rel="noopener noreferrer" className="external-link">
              1688 原始链接 <ExportOutlined />
            </a>
            <span className="offer-id mono">平台商品 ID {offer.offerId}</span>
          </div>
          {result && !result.reliableMatch && (
            <div className="ai-offer-create" aria-label={`从真实货源创建内部 SKU 入口 ${offer.offerId}`}>
              <Button
                icon={<PlusOutlined />}
                disabled={!canSearch}
                onClick={() => {
                  setCreatedSku(null);
                  setCreateOffer(offer);
                }}
              >
                从此真实货源创建新的内部 SKU
              </Button>
              <span className="mini-note">
                无可靠内部匹配时，由采购人工核对并建档绑定；不由 AI 自动完成，不创建采购单，不修改库存或财务。
              </span>
            </div>
          )}
        </div>
        <div className="ai-card-score">
          <span className="ai-score-label">余弦相似分</span>
          <strong className="ai-score-value">{score(candidate.score)}</strong>
          <span className="ai-score-threshold">阈值 {threshold(evidence.threshold)}</span>
        </div>
      </article>
    );
  };

  return (
    <div className="page ai-page">
      <div className="page-head">
        <div>
          <h1 className="page-title">以图找货</h1>
        </div>
        <div className="ai-role-chip" aria-label="当前演示身份与 AI 建议标识">
          <DataSourceTag kind="AI_SUGGESTION" />
          <span>
            当前身份：{me?.operator.name}（{me?.roleLabel}）
          </span>
        </div>
      </div>

      <div className="ai-grid">
        <section className="panel ai-upload-panel" aria-label="上传图片检索">
          <div className="panel-head">
            <h2 className="panel-title">
              <CameraOutlined /> 上传商品图片
            </h2>
          </div>
          <div className="ai-upload-body">
            {!canSearch && (
              <Alert
                type="warning"
                showIcon
                message="当前身份不能上传图片检索"
                description={`以图找货是采购动作。当前演示身份「${me?.operator.name}（${me?.roleLabel}）」${
                  me?.readOnly ? '为只读角色，' : ''
                }不能上传图片或获取候选；请切换到采购视角。`}
              />
            )}
            {status && !status.available && (
              <Alert
                type="error"
                showIcon
                message="本地 AI 模型不可用，上传不会返回任何候选"
                description={`${status.unavailableMessage ?? '模型不可用。'}${
                  status.unavailableCode ? `（${status.unavailableCode}）` : ''
                }`}
              />
            )}
            <div className="ai-upload-layout">
              <Upload.Dragger
                className="ai-uploader"
                accept="image/jpeg,image/png,image/webp"
                showUploadList={false}
                multiple={false}
                disabled={!canSearch || status?.available === false || phase === 'uploading'}
                beforeUpload={(file) => {
                  void handleFile(file);
                  return false;
                }}
              >
                <p className="ai-upload-icon">
                  <CloudUploadOutlined />
                </p>
                <p className="ai-upload-title">
                  {canSearch ? '拖拽图片到此处，或点击选择图片' : '仅采购角色可以上传图片'}
                </p>
                <p className="ai-upload-hint">
                  支持 JPEG / PNG / WebP，单张不超过 10 MB。
                </p>
              </Upload.Dragger>
              {previewUrl && (
                <div className="ai-preview" aria-label="已选择的上传图片预览">
                  <img src={previewUrl} alt="已选择的上传图片预览" />
                  <span>{selectedFileName}</span>
                </div>
              )}
            </div>
            <div className={`ai-phase ai-phase-${phase}`} role="status" aria-live="polite">
              {phase === 'uploading' ? <Spin size="small" /> : <ThunderboltOutlined />}
              <span>{phaseText}</span>
              {selectedFileName && <span className="ai-phase-file">· {selectedFileName}</span>}
            </div>
            {searchError && (
              <Alert
                className="ai-search-error"
                type="error"
                showIcon
                message="检索失败，未返回任何候选"
                description={
                  <>
                    <div>{searchError.message}</div>
                    <div className="ai-error-code">
                      错误代码：{searchError.code} · 类别：{searchError.category}
                    </div>
                  </>
                }
              />
            )}
          </div>
        </section>

        <section className="panel ai-status-panel" aria-label="本地模型与索引状态">
          <div className="panel-head">
            <h2 className="panel-title">
              <ExperimentOutlined /> 本地模型与索引
            </h2>
          </div>
          <div className="ai-status-body">
            {statusError && !status ? (
              <Alert
                type="warning"
                showIcon
                message="无法读取本地 AI 状态"
                description={`${statusError.message}（${statusError.code}）`}
                action={
                  <Button size="small" icon={<ReloadOutlined />} onClick={() => setStatusTick((tick) => tick + 1)}>
                    重试
                  </Button>
                }
              />
            ) : !status ? (
              <div className="state-block" role="status" aria-live="polite">
                <Spin />
                <span>正在读取本地模型与索引状态…</span>
              </div>
            ) : (
              <>
                <div className={`ai-status-banner ${status.available ? 'ok' : 'error'}`}>
                  {status.available ? <CheckCircleOutlined /> : <WarningOutlined />}
                  <div>
                    <strong>{status.available ? '本地模型可用' : '本地模型不可用'}</strong>
                    <span>{status.model.providerLabel}</span>
                  </div>
                  <span className={`pill ${status.available ? 'pill-ok' : 'pill-unreliable'}`}>
                    {status.available ? '可用' : status.unavailableCode ?? 'UNAVAILABLE'}
                  </span>
                </div>
                {statusError && (
                  <Alert
                    type="warning"
                    showIcon
                    message="刷新模型状态失败，以下为上次读取结果"
                    description={statusError.message}
                    action={
                      <Button size="small" icon={<ReloadOutlined />} onClick={() => setStatusTick((tick) => tick + 1)}>
                        重试
                      </Button>
                    }
                  />
                )}
                <dl className="ai-kv-list">
                  <div>
                    <dt>提供方</dt>
                    <dd>{status.model.providerLabel}（{status.model.provider}）</dd>
                  </div>
                  <div>
                    <dt>模型</dt>
                    <dd className="mono">{status.model.modelId}</dd>
                  </div>
                  <div>
                    <dt>固定版本</dt>
                    <dd className="mono hash">{status.model.modelRevision}</dd>
                  </div>
                  <div>
                    <dt>权重 SHA-256</dt>
                    <dd className="mono hash">{status.model.modelSha256 ?? '—'}</dd>
                  </div>
                  <div>
                    <dt>许可证与来源</dt>
                    <dd>
                      {status.model.license}
                      <div className="ai-kv-note">{status.model.licenseNote}</div>
                    </dd>
                  </div>
                  <div>
                    <dt>运行时</dt>
                    <dd>
                      {status.model.runtime} {status.model.runtimeVersion} · 向量维度 {status.model.dimension}
                    </dd>
                  </div>
                  <div>
                    <dt>预处理版本</dt>
                    <dd className="mono">{status.model.preprocessVersion}</dd>
                  </div>
                  <div>
                    <dt>权重位置</dt>
                    <dd>
                      {status.model.weightsInRepo ? '仓库内' : '仅本地缓存，不随仓库分发'}
                      {status.model.modelDirectory && (
                        <div className="ai-kv-note mono">{status.model.modelDirectory}</div>
                      )}
                    </dd>
                  </div>
                  <div>
                    <dt>阈值 / Top-K</dt>
                    <dd>
                      余弦相似分 ≥ {threshold(status.threshold)} 才标记为已可靠匹配 · 最多 Top-{status.topK}
                    </dd>
                  </div>
                  <div>
                    <dt>嵌入索引</dt>
                    <dd>
                      {status.index.state === 'READY'
                        ? '已就绪（已缓存）'
                        : status.index.state === 'STALE'
                          ? '需要重建（模型/图片变化后自动重建）'
                          : '尚未构建（首次检索时在准备阶段建立并缓存）'}
                      <div className="ai-kv-note">
                        已索引 {status.index.indexedOffers} / {status.index.totalOffers} 条真实货源
                        {status.index.buildMs > 0 ? ` · 构建耗时 ${status.index.buildMs} ms` : ''}
                        {status.index.builtAt ? ` · 构建于 ${formatDateTime(status.index.builtAt)}` : ''}
                      </div>
                    </dd>
                  </div>
                </dl>
                {status.index.skippedOffers.length > 0 && (
                  <div className="ai-skipped-list" aria-label="索引明确跳过的货源">
                    <strong>明确跳过（不使用替代图）</strong>
                    {status.index.skippedOffers.map((skipped) => (
                      <div key={skipped.offerId} className="ai-skipped-row">
                        <span className="mono">{skipped.offerId}</span>
                        <span className="pill pill-ghost">{skipped.reason}</span>
                        <span>{skipped.detail}</span>
                      </div>
                    ))}
                  </div>
                )}
              </>
            )}
          </div>
        </section>
      </div>

      {result && (
        <div className="ai-results">
          {createdSku && (
            <Alert
              className="ai-created-alert"
              type="success"
              showIcon
              message={`已人工创建内部 SKU ${createdSku.skuCode}`}
              description={
                <div className="create-sku-links">
                  <span>{createdSku.message}</span>
                  <Link to={`/catalog/skus/${encodeURIComponent(createdSku.skuCode)}`} className="text-link">
                    查看新内部 SKU <ArrowRightOutlined />
                  </Link>
                  <Link
                    to={`/sourcing?sku=${encodeURIComponent(createdSku.skuCode)}`}
                    className="text-link"
                  >
                    查看供应商比较与确认货源 <ArrowRightOutlined />
                  </Link>
                </div>
              }
            />
          )}
          <section
            className={`panel ai-banner-panel ${result.reliableMatch ? 'ok' : 'warn'}`}
            aria-label="匹配可靠性"
          >
            <div className="ai-reliability-banner" role="status">
              <div className="ai-reliability-icon">
                {result.reliableMatch ? <CheckCircleOutlined /> : <WarningOutlined />}
              </div>
              <div className="ai-reliability-copy">
                <div className="ai-reliability-title">{result.statusLabel}</div>
                <div className="ai-reliability-note">{result.reliabilityNote}</div>
              </div>
              <DataSourceTag kind="AI_SUGGESTION" />
            </div>
          </section>

          <section className="panel ai-meta-panel" aria-label="本次检索信息">
            <div className="panel-head">
              <h2 className="panel-title">
                <SafetyCertificateOutlined /> 检索信息与人工确认
              </h2>
              <span className="panel-hint">AI 建议 · 仅候选，需人工确认</span>
            </div>
            <div className="ai-meta-body">
              <div className="ai-meta-grid">
                <div className="ai-meta-item">
                  <span>查询图</span>
                  <strong>
                    {result.query.fileName} · {result.query.format}{' '}
                    {result.query.width}×{result.query.height} · {formatBytes(result.query.byteSize)}
                  </strong>
                </div>
                <div className="ai-meta-item">
                  <span>查询图 SHA-256</span>
                  <strong className="mono hash">{result.query.sha256}</strong>
                </div>
                <div className="ai-meta-item">
                  <span>查询图 pHash（{result.query.phashAlgorithm}）</span>
                  <strong className="mono">{result.query.phash}</strong>
                </div>
                <div className="ai-meta-item">
                  <span>阈值与策略</span>
                  <strong>
                    {threshold(result.threshold)} · {result.thresholdPolicy}
                  </strong>
                </div>
                <div className="ai-meta-item">
                  <span>本次服务端耗时</span>
                  <strong>{result.latencyMs} ms（预热后目标 &lt; 5000 ms）</strong>
                </div>
                <div className="ai-meta-item">
                  <span>模型</span>
                  <strong>
                    {result.model.providerLabel} · {result.model.modelRevision.slice(0, 12)}…
                  </strong>
                </div>
                <div className="ai-meta-item">
                  <span>索引</span>
                  <strong>
                    {result.index.indexedOffers} / {result.index.totalOffers} 条货源 ·{' '}
                    {result.index.cacheHit ? '缓存命中' : `${result.index.buildMs} ms 新建`}
                  </strong>
                </div>
                <div className="ai-meta-item">
                  <span>模型权重哈希</span>
                  <strong className="mono hash">{result.model.modelSha256 ?? '—'}</strong>
                </div>
                <div className="ai-meta-item">
                  <span>数据来源标识</span>
                  <strong>
                    AI 建议（{result.dataSource}）· 候选商品字段分别标记真实 1688 快照与内部目录主数据
                  </strong>
                </div>
              </div>
              <div className="ai-confirm-callout" role="note">
                <strong>
                  <SafetyCertificateOutlined /> 仅候选，不自动采用
                </strong>
                {!result.reliableMatch && (
                  <p className="ai-create-hint" role="note">
                    <WarningOutlined /> 未可靠匹配：不可视为确定内部 SKU。
                  </p>
                )}
                <Link to="/catalog" className="text-link">
                  候选不足？到商品与货源人工浏览 <ArrowRightOutlined />
                </Link>
              </div>
            </div>
          </section>

          <section className="panel ai-candidates-panel" aria-label="内部 SKU 候选">
            <div className="panel-head">
              <h2 className="panel-title">
                <CameraOutlined /> 内部 SKU 候选
                <span className="count-chip">本次 {result.skus.length} 个 · 最多 Top-{result.topK}</span>
              </h2>
            </div>
            {result.skus.length > 0 ? (
              <div className="ai-candidate-list">{result.skus.map(renderSku)}</div>
            ) : (
              <div className="empty-state">
                <div className="empty-title">没有内部 SKU 候选</div>
                <div className="empty-note">没有内部 SKU 候选。</div>
              </div>
            )}
          </section>

          <section className="panel ai-candidates-panel" aria-label="1688 货源候选">
            <div className="panel-head">
              <h2 className="panel-title">
                <ShopOutlined /> 1688 货源候选
                <span className="count-chip">本次 {result.offers.length} 个 · 最多 Top-{result.topK}</span>
              </h2>
            </div>
            {result.offers.length > 0 ? (
              <div className="ai-candidate-list">{result.offers.map(renderOffer)}</div>
            ) : (
              <div className="empty-state">
                <div className="empty-title">没有 1688 货源候选</div>
                <div className="empty-note">没有 1688 货源候选。</div>
              </div>
            )}
          </section>
        </div>
      )}

      {createOffer && operatorId && (
        <CreateSkuFromOfferModal
          open={createOffer !== null}
          offer={createOffer}
          operatorId={operatorId}
          onCancel={() => setCreateOffer(null)}
          onCreated={(created) => setCreatedSku(created)}
        />
      )}
    </div>
  );
}

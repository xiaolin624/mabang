import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Button, Input, InputNumber, Popover } from 'antd';
import {
  ArrowRightOutlined,
  CheckCircleOutlined,
  ExportOutlined,
  InfoCircleOutlined,
  LockOutlined,
  PlusOutlined,
  ReloadOutlined,
  ShopOutlined,
  SwapOutlined,
  ThunderboltOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiGet, apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  ComparisonOffer,
  OfferBindingResult,
  SourceConfirmationResult,
  SourcingWeights,
  SupplierComparison,
} from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

const DEFAULT_WEIGHTS: SourcingWeights = { price: 40, leadTime: 25, quality: 25, platformYears: 10 };

const WEIGHT_FIELDS: { key: keyof SourcingWeights; label: string; ariaLabel: string }[] = [
  { key: 'price', label: '单价', ariaLabel: '单价权重' },
  { key: 'leadTime', label: '交期（内部模拟）', ariaLabel: '交期权重' },
  { key: 'quality', label: '历史合格率（内部模拟）', ariaLabel: '质量权重' },
  { key: 'platformYears', label: '平台年限', ariaLabel: '平台年限权重' },
];

const NOTE_LABELS: Record<string, string> = {
  price: '单价',
  moq: '起订量',
  platformYears: '平台年限',
  internalMetrics: '内部模拟指标',
  customization: '定制能力',
  recommendation: 'AI 推荐',
  missing: '缺失字段',
  autoSelection: '自动选择边界',
  confirmed: '人工确认',
};

/**
 * T3 供应商比较页：同一内部 SKU 下的真实 1688 货源比较、缺失值标识、内部模拟指标、
 * 确定性可解释推荐（权重可配置）、采购人工确认与多货源绑定。
 * 页面不自动确认任何货源，也不创建采购单或修改库存/财务。
 */
export default function SourcingPage() {
  const { me, operatorId } = useOperator();
  const [searchParams, setSearchParams] = useSearchParams();
  const initialSku = searchParams.get('sku')?.trim() || 'SKU-0001';
  const [skuInput, setSkuInput] = useState(initialSku);
  const [activeSku, setActiveSku] = useState(initialSku);
  const [quantity, setQuantity] = useState<number | null>(100);
  const [weightsInput, setWeightsInput] = useState<SourcingWeights>(DEFAULT_WEIGHTS);
  const [appliedWeights, setAppliedWeights] = useState<SourcingWeights | null>(null);
  const [data, setData] = useState<SupplierComparison | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [loading, setLoading] = useState(false);
  const [reloadTick, setReloadTick] = useState(0);
  const [mutError, setMutError] = useState<ApiRequestError | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busyOfferId, setBusyOfferId] = useState<string | null>(null);
  const [bindOfferId, setBindOfferId] = useState('');
  const [binding, setBinding] = useState(false);
  const [bindError, setBindError] = useState<string | null>(null);
  const requestSeq = useRef(0);
  const canManage = me?.permissions.includes('SOURCE_CONFIRM') === true;

  useEffect(() => {
    const param = searchParams.get('sku')?.trim();
    const next = param && param.length > 0 ? param : 'SKU-0001';
    setActiveSku(next);
    setSkuInput(next);
  }, [searchParams]);

  useEffect(() => {
    setSuccess(null);
    setMutError(null);
    setBindError(null);
  }, [operatorId, activeSku]);

  useEffect(() => {
    if (!operatorId || !activeSku) {
      return undefined;
    }
    const seq = requestSeq.current + 1;
    requestSeq.current = seq;
    setLoading(true);
    setError(null);
    setData((previous) => (previous && previous.skuCode === activeSku ? previous : null));
    const params: Record<string, string | number> = {};
    if (quantity !== null) {
      params.quantity = quantity;
    }
    if (appliedWeights) {
      params.weightPrice = appliedWeights.price;
      params.weightLeadTime = appliedWeights.leadTime;
      params.weightQuality = appliedWeights.quality;
      params.weightPlatformYears = appliedWeights.platformYears;
    }
    apiGet<SupplierComparison>(
      `/api/sourcing/skus/${encodeURIComponent(activeSku)}/comparison`,
      operatorId,
      params,
    )
      .then((result) => {
        if (seq !== requestSeq.current) {
          return;
        }
        setData(result);
        setWeightsInput(appliedWeights === null ? result.defaultWeights : result.weights);
      })
      .catch((requestError: unknown) => {
        if (seq !== requestSeq.current) {
          return;
        }
        setError(asApiError(requestError));
        setData(null);
      })
      .finally(() => {
        if (seq === requestSeq.current) {
          setLoading(false);
        }
      });
    return undefined;
  }, [operatorId, activeSku, quantity, appliedWeights, reloadTick]);

  const applySku = () => {
    const value = skuInput.trim();
    if (!value) {
      return;
    }
    setSuccess(null);
    setMutError(null);
    if (value === activeSku) {
      setReloadTick((tick) => tick + 1);
      return;
    }
    const next = new URLSearchParams(searchParams);
    next.set('sku', value);
    setSearchParams(next);
  };

  const applyWeights = () => {
    setMutError(null);
    setSuccess(null);
    if (
      appliedWeights
      && appliedWeights.price === weightsInput.price
      && appliedWeights.leadTime === weightsInput.leadTime
      && appliedWeights.quality === weightsInput.quality
      && appliedWeights.platformYears === weightsInput.platformYears
    ) {
      setReloadTick((tick) => tick + 1);
      return;
    }
    setAppliedWeights({ ...weightsInput });
  };

  const resetWeights = () => {
    setMutError(null);
    setSuccess(null);
    setAppliedWeights(null);
    setWeightsInput(data ? data.defaultWeights : DEFAULT_WEIGHTS);
    setReloadTick((tick) => tick + 1);
  };

  const handleConfirm = async (offerId: string) => {
    if (!canManage || !operatorId || busyOfferId) {
      return;
    }
    setBusyOfferId(offerId);
    setMutError(null);
    setSuccess(null);
    try {
      const result = await apiPost<SourceConfirmationResult>(
        `/api/sourcing/skus/${encodeURIComponent(activeSku)}/confirm`,
        operatorId,
        { offerId },
      );
      setSuccess(result.message);
      setReloadTick((tick) => tick + 1);
    } catch (requestError) {
      setMutError(asApiError(requestError));
    } finally {
      setBusyOfferId(null);
    }
  };

  const handleBind = async () => {
    if (!canManage || !operatorId || binding) {
      return;
    }
    const offerId = bindOfferId.trim();
    if (!offerId) {
      setBindError('请输入要绑定的真实 1688 货源 ID。');
      return;
    }
    setBinding(true);
    setBindError(null);
    setMutError(null);
    setSuccess(null);
    try {
      const result = await apiPost<OfferBindingResult>(
        `/api/sourcing/skus/${encodeURIComponent(activeSku)}/offers/${encodeURIComponent(offerId)}/bind`,
        operatorId,
        {},
      );
      setBindOfferId('');
      setSuccess(result.message);
      setReloadTick((tick) => tick + 1);
    } catch (requestError) {
      const apiError = asApiError(requestError);
      setBindError(`${apiError.message}（${apiError.code}）`);
    } finally {
      setBinding(false);
    }
  };

  const renderOffer = (card: ComparisonOffer) => {
    const { offer } = card;
    const isConfirmed = data?.confirmedSource?.offerId === offer.offerId;
    const moqConstraint = card.hardConstraints.find((constraint) => constraint.key === 'MOQ');
    const customConstraint = card.hardConstraints.find((constraint) => constraint.key === 'CUSTOMIZATION');
    return (
      <article
        key={offer.offerId}
        className={`sourcing-offer-card ${card.recommended ? 'recommended' : ''} ${isConfirmed ? 'confirmed' : ''}`}
        aria-label={`供应商货源 #${card.rank} ${offer.offerId}`}
      >
        <div className="sourcing-offer-head">
          <div className="sourcing-offer-thumb">
            <ProductImage compact src={offer.imagePath} alt={offer.title} cached={offer.imageCached} />
          </div>
          <div className="sourcing-offer-main">
            <div className="sourcing-offer-tags">
              <span className="pill pill-amber"><SwapOutlined /> 推荐排序 #{card.rank}</span>
              {card.recommended && <span className="pill pill-ok">系统推荐（仅建议）</span>}
              <DataSourceTag kind={offer.dataSource} label={offer.dataSourceLabel} />
              <DataSourceTag kind={card.rankingDataSource} label={card.rankingDataSourceLabel} />
              <span className={`pill ${card.customization.evidenced ? 'pill-ok' : 'pill-unreliable'}`}>
                {card.customization.evidenced ? <CheckCircleOutlined /> : <WarningOutlined />}
                {card.customization.label}
              </span>
              {isConfirmed && <span className="pill pill-ok">当前已确认货源</span>}
              <span className="pill pill-ghost">
                平台商品 ID · <span className="mono">{offer.offerId}</span>
              </span>
            </div>
            <h3 className="offer-title">
              <Link to={`/catalog/offers/${encodeURIComponent(offer.offerId)}`}>{offer.title}</Link>
            </h3>
            <div className="offer-supplier">
              <ShopOutlined />
              <span>{offer.supplier.name}</span>
              <span className="meta-sep">·</span>
              <span className={offer.supplier.yearsOnPlatformMissing ? 'years-missing' : 'years-value'}>
                平台年限：{card.snapshotFields.platformYears.display}
              </span>
              <span className="meta-sep">·</span>
              <span>来源频道「{offer.channel.keyword}」</span>
            </div>
          </div>
          <div className="sourcing-score-card" aria-label={`推荐得分 ${offer.offerId}`}>
            <span className="ai-score-label">AI 推荐得分（仅建议）</span>
            <strong className="sourcing-score-value">{card.scoreDisplay}</strong>
            <span className="sourcing-score-rank">排名 #{card.rank} / {data?.offerCount ?? 0}</span>
            <span className="sourcing-score-completeness">{card.dataCompleteness.label}</span>
          </div>
        </div>

        <div className="sourcing-snapshot-grid" aria-label={`真实快照字段 ${offer.offerId}`}>
          <div className="sourcing-field">
            <span className="fact-label">单价（真实 1688 快照）<DataSourceTag kind="REAL_1688_SNAPSHOT" /></span>
            <strong className={card.snapshotFields.listPrice.missing ? 'sourcing-missing' : 'sourcing-price'}>
              {card.snapshotFields.listPrice.display}
            </strong>
            <small>{card.snapshotFields.listPrice.missing ? '未提供，不用其他字段补齐' : offer.priceNote}</small>
          </div>
          <div className="sourcing-field">
            <span className="fact-label">起订量（真实 1688 快照）<DataSourceTag kind="REAL_1688_SNAPSHOT" /></span>
            <strong className={card.snapshotFields.moq.missing ? 'sourcing-missing' : undefined}>
              {card.snapshotFields.moq.missing ? (
                <><WarningOutlined /> {card.snapshotFields.moq.display}</>
              ) : card.snapshotFields.moq.display}
            </strong>
            <small>
              {card.snapshotFields.moq.missing
                ? `平台列表未展示；原文：${card.snapshotFields.moq.text ?? '未展示'}（不推定数字）`
                : '1688 列表卡片口径；未在详情页复核'}
            </small>
          </div>
          <div className="sourcing-field">
            <span className="fact-label">起订量评估（硬约束）</span>
            <strong className={`sourcing-moq-status sourcing-moq-${card.moqAssessment.status.toLowerCase()}`}>
              {card.moqAssessment.label}
            </strong>
            <small>{card.moqAssessment.detail}</small>
          </div>
          <div className="sourcing-field">
            <span className="fact-label">平台年限（真实 1688 快照）<DataSourceTag kind="REAL_1688_SNAPSHOT" /></span>
            <strong className={card.snapshotFields.platformYears.missing ? 'sourcing-missing' : undefined}>
              {card.snapshotFields.platformYears.display}
            </strong>
            <small>
              {card.snapshotFields.platformYears.missing
                ? `平台列表未展示；缺失不按 0 年补值。${card.snapshotFields.platformYears.note}`
                : '来自 1688 列表卡片；仅作参考'}
            </small>
          </div>
        </div>

        <div className="sourcing-internal-box" aria-label={`内部模拟指标 ${offer.offerId}`}>
          <div className="sourcing-block-title">
            <ThunderboltOutlined /> 内部模拟指标（不是 1688 平台字段）
            <DataSourceTag kind={card.internalMetrics.dataSource} label={card.internalMetrics.dataSourceLabel} />
          </div>
          <div className="sourcing-internal-grid">
            <div>
              <span className="fact-label">交期（内部模拟）</span>
              <strong>{card.internalMetrics.leadTimeDisplay}</strong>
              <small>{card.internalMetrics.leadTimeMissing ? '未提供，不按 0 天补值' : `内部模拟样本 ${card.internalMetrics.sampleSize ?? '—'} 条`}</small>
            </div>
            <div>
              <span className="fact-label">历史合格率（内部模拟）</span>
              <strong>{card.internalMetrics.qualificationRateDisplay}</strong>
              <small>{card.internalMetrics.qualificationRateMissing ? '未提供，不按 0 分补值' : '演示配置，不代表真实履约表现'}</small>
            </div>
            <div className="sourcing-internal-note">{card.internalMetrics.note}</div>
          </div>
        </div>

        <div className="sourcing-constraints" aria-label={`硬约束 ${offer.offerId}`}>
          <div className="sourcing-constraint">
            <span className="fact-label">起订量（硬约束）</span>
            <strong>{moqConstraint?.statusLabel ?? card.moqAssessment.label}</strong>
            <small>{moqConstraint?.detail ?? card.moqAssessment.detail}</small>
          </div>
          <div className="sourcing-constraint">
            <span className="fact-label">定制能力（硬约束）</span>
            <strong>{customConstraint?.statusLabel ?? card.customization.label}</strong>
            <small>{card.customization.note}</small>
          </div>
          <div className="sourcing-constraint">
            <span className="fact-label">定制证据（真实 1688 标题）</span>
            <strong>{card.customization.label}</strong>
            <small>{card.customization.evidenceText}</small>
          </div>
        </div>

        <div className="sourcing-factors" aria-label={`推荐因子 ${offer.offerId}`}>
          <div className="sourcing-block-title">
            <InfoCircleOutlined /> 推荐因子与公式（逐项可解释）
          </div>
          <div className="sourcing-factor-list">
            {card.factors.map((factor) => (
              <div className={`sourcing-factor ${factor.available ? '' : 'missing'}`} key={factor.key}>
                <div className="sourcing-factor-head">
                  <span className="sourcing-factor-label">{factor.label}</span>
                  <DataSourceTag kind={factor.dataSource} label={factor.dataSourceLabel} />
                </div>
                <div className="sourcing-factor-values">
                  <strong>{factor.valueDisplay}</strong>
                  {factor.available && factor.score !== null ? (
                    <span>
                      得分 {factor.score.toFixed(2)} · 权重 {factor.weight} · 归一化权重{' '}
                      {factor.normalizedWeight === null ? '—' : `${factor.normalizedWeight.toFixed(2)}%`} · 贡献{' '}
                      {factor.contribution === null ? '—' : factor.contribution.toFixed(2)}
                    </span>
                  ) : (
                    <span>未提供 · 不按 0 分补值 · 权重重新分配</span>
                  )}
                </div>
                <small className="sourcing-factor-explain">{factor.explanation}</small>
              </div>
            ))}
          </div>
        </div>

        <div className="sourcing-reasons" aria-label={`推荐理由 ${offer.offerId}`}>
          <div className="sourcing-block-title">
            <ThunderboltOutlined /> 推荐理由（逐项、可解释）
          </div>
          <ul className="sourcing-reason-list">
            {card.reasons.map((reason, index) => (
              <li key={`${reason.key}-${index}`}>
                <DataSourceTag kind={reason.dataSource} label={reason.dataSourceLabel} />
                <strong>{reason.label}：</strong>
                <span>{reason.text}</span>
              </li>
            ))}
          </ul>
        </div>

        <div className="sourcing-completeness">
          <InfoCircleOutlined />
          <span>
            <strong>{card.dataCompleteness.label}</strong>（{card.dataCompleteness.availableFields}/
            {card.dataCompleteness.totalFields} 字段可用）· {card.dataCompleteness.note}
          </span>
        </div>

        <div className="sourcing-source-row">
          <div className="sourcing-source-info">
            <span>
              <strong>来源数据</strong>：快照 <span className="mono">{card.sourceData.snapshotId}</span> · 采集{' '}
              {formatDateTime(card.sourceData.capturedAt)} · 来源数据标识 {card.sourceData.dataSource}
            </span>
            <span>
              原始页 <span className="mono">{card.sourceData.rawFile}</span> · 原始页 SHA-256{' '}
              <span className="mono hash">{card.sourceData.rawSha256}</span>
            </span>
            <span>
              <strong>来源链接</strong>：<a href={offer.url} target="_blank" rel="noopener noreferrer">{offer.url}</a>
            </span>
          </div>
          <div className="sourcing-source-links">
            <a href={offer.url} target="_blank" rel="noopener noreferrer" className="external-link">
              1688 原始链接 <ExportOutlined />
            </a>
            <Link to={`/catalog/offers/${encodeURIComponent(offer.offerId)}`} className="text-link">
              查看货源详情 <ArrowRightOutlined />
            </Link>
          </div>
        </div>

        <div className="sourcing-offer-actions">
          <Button
            type="primary"
            onClick={() => {
              void handleConfirm(offer.offerId);
            }}
            loading={busyOfferId === offer.offerId}
            disabled={!canManage || isConfirmed || busyOfferId !== null}
          >
            {isConfirmed ? '当前已确认' : '确认此货源'}
          </Button>
          <span className="mini-note">
            {canManage
              ? isConfirmed
                ? '已由采购人工确认；可确认其他货源改选，历史确认与审计保留。'
                : '人工确认只记录货源选择并进入审计；系统不会自动选中，不创建采购单，不修改库存或财务。'
              : `只有采购可以确认货源；当前角色「${me?.roleLabel ?? ''}」${me?.readOnly ? '为只读角色，' : ''}无权操作。`}
          </span>
        </div>
      </article>
    );
  };

  return (
    <div className="page sourcing-page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">T3 供应商比较 · 真实 1688 快照 + 内部模拟指标 + AI 建议</div>
          <h1 className="page-title">供应商比较</h1>
          <p className="page-subtitle">
            比较同一内部 SKU 下的全部真实 1688 货源：单价、起订量、平台年限、来源链接与来源数据来自真实快照；
            交期与历史合格率为明确标注的内部模拟指标；推荐排序是确定性、可解释规则的 AI 建议，权重可配置。
            系统优先推荐主货源但绝不自动选中，采购可自由选择任一货源并人工确认。
          </p>
        </div>
        <div className="page-actions">
          <DataSourceTag kind="REAL_1688_SNAPSHOT" />
          <DataSourceTag kind="INTERNAL_SIMULATION" />
          <DataSourceTag kind="AI_SUGGESTION" />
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

      <section className="panel sourcing-controls" aria-label="比较对象、采购数量与推荐权重">
        <div className="panel-head">
          <h2 className="panel-title"><SwapOutlined /> 比较对象与可配置推荐权重</h2>
          <span className="panel-hint">权重只影响 AI 建议排序；不改变真实快照字段，也不会自动确认货源</span>
        </div>
        <div className="sourcing-control-grid">
          <label className="override-field sourcing-sku-field">
            <span>内部 SKU 编码</span>
            <div className="sourcing-inline">
              <Input
                aria-label="内部 SKU 编码"
                value={skuInput}
                onChange={(event) => setSkuInput(event.target.value)}
                onPressEnter={applySku}
                placeholder="SKU-0001"
                disabled={loading}
              />
              <Button type="primary" onClick={applySku} loading={loading && !data}>
                加载比较
              </Button>
            </div>
          </label>
          <label className="override-field sourcing-quantity-field">
            <span>采购数量（用于评估起订量是否满足）</span>
            <InputNumber
              aria-label="采购数量"
              min={1}
              max={1_000_000}
              value={quantity}
              onChange={(value) => setQuantity(typeof value === 'number' ? value : null)}
              placeholder="未指定"
              style={{ width: '100%' }}
            />
            <span className="mini-note">
              留空为未评估；起订量缺失时不能视为满足，需采购在下单时显式确认。
            </span>
          </label>
        </div>
        <div className="sourcing-weight-panel" aria-label="推荐权重配置">
          <div className="sourcing-weight-head">
            <strong>推荐权重（可配置，0–100，总和须大于 0）</strong>
            <span className="mini-note">
              默认值来自服务端配置 mabang.sourcing.weights；请求级覆盖仅用于本次排序。
              {data && (
                <>
                  {' '}当前权重来源：{data.weightsSource === 'REQUEST_OVERRIDE' ? '请求覆盖（仅本次）' : '服务端默认配置'}
                  ；默认权重：单价 {data.defaultWeights.price} / 交期 {data.defaultWeights.leadTime} / 质量{' '}
                  {data.defaultWeights.quality} / 平台年限 {data.defaultWeights.platformYears}。
                </>
              )}
            </span>
          </div>
          <div className="sourcing-weight-grid">
            {WEIGHT_FIELDS.map((field) => (
              <label className="sourcing-weight-field" key={field.key}>
                <span>{field.label}</span>
                <InputNumber
                  aria-label={field.ariaLabel}
                  min={0}
                  max={100}
                  value={weightsInput[field.key]}
                  onChange={(value) => {
                    const next = typeof value === 'number' ? value : 0;
                    setWeightsInput((previous) => ({ ...previous, [field.key]: next }));
                  }}
                  style={{ width: '100%' }}
                />
              </label>
            ))}
            <div className="sourcing-weight-actions">
              <Button type="primary" onClick={applyWeights} disabled={loading && !data}>
                应用权重
              </Button>
              <Button icon={<ReloadOutlined />} onClick={resetWeights} disabled={loading && !data}>
                恢复默认权重
              </Button>
            </div>
          </div>
        </div>
      </section>

      {!canManage && (
        <div className="readonly-notice" role="note" aria-label="只读或无权提示">
          <LockOutlined />
          <span>
            当前角色「{me?.roleLabel}」{me?.readOnly ? '为只读角色' : '无权操作'}；
            只有采购可以确认货源、绑定货源或从真实货源创建内部 SKU。比较、缺失值、推荐理由与来源数据仍可查看。
          </span>
        </div>
      )}

      {error && !data ? (
        <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
      ) : !data ? (
        <LoadingBlock text="正在读取供应商比较、来源证据与推荐理由…" />
      ) : (
        <>
          {success && (
            <div className="override-success sourcing-success" role="status">
              <CheckCircleOutlined /> {success}
            </div>
          )}
          {mutError && (
            <div className="override-error sourcing-mut-error" role="alert">
              <WarningOutlined /> {mutError.message}（{mutError.code}）
            </div>
          )}

          <section className="panel sourcing-sku-summary" aria-label="内部 SKU 比较概览">
            <div className="sourcing-sku-summary-main">
              <div className="ai-card-tags">
                {data.isMainSku && <span className="pill pill-amber">主推 SKU</span>}
                <DataSourceTag kind="INTERNAL_CATALOG" />
                <span className="pill pill-ghost">内部分类 · {data.category}</span>
                <span className="pill pill-ghost">关联 {data.offerCount} 个真实 1688 货源</span>
              </div>
              <h2 className="replenishment-title">{data.skuName}</h2>
              <div className="product-meta">
                <span className="mono">{data.skuCode}</span>
                <span className="meta-sep">·</span>
                <span>请求采购数量：{data.requestedQuantity === null ? '未指定（起订量未评估）' : `${data.requestedQuantity} 个`}</span>
                <span className="meta-sep">·</span>
                <span>{data.requestedQuantityNote}</span>
              </div>
            </div>
            <div className="sourcing-sku-summary-actions">
              <Link to={`/catalog/skus/${encodeURIComponent(data.skuCode)}`} className="text-link">
                查看内部 SKU 详情 <ArrowRightOutlined />
              </Link>
              <Link to="/catalog" className="text-link">返回商品与货源目录</Link>
            </div>
          </section>

          {data.recommendation && (
            <section className="panel sourcing-reco-panel" aria-label="AI 推荐排序（仅建议）">
              <div className="panel-head">
                <h2 className="panel-title">
                  <ThunderboltOutlined /> AI 推荐排序（仅建议）
                  <DataSourceTag kind={data.recommendation.dataSource} label={data.recommendation.dataSourceLabel} />
                </h2>
                <span className="panel-hint">系统优先推荐主货源，但绝不自动选中；必须由采购人工核对并确认</span>
              </div>
              <div className="sourcing-reco-body">
                <div className="sourcing-reco-winner">
                  <span className="sourcing-reco-kicker">系统优先推荐</span>
                  <strong>
                    <span className="mono">{data.recommendation.offerId}</span> · {data.recommendation.offerTitle}
                  </strong>
                  <span>
                    综合推荐得分 {data.recommendation.score === null ? '无法评分' : data.recommendation.score.toFixed(2)}
                    （{data.recommendation.label}）
                  </span>
                </div>
                <div className="sourcing-reco-note" role="note">
                  <WarningOutlined /> {data.recommendation.note}
                </div>
                <div className="sourcing-reco-auto">
                  推荐自动选中：<strong>{data.recommendation.autoSelected ? '是' : '否'}</strong>
                  <span className="meta-sep">·</span>
                  当前已确认货源：<strong>{data.confirmedSource ? data.confirmedSource.offerId : '尚未人工确认'}</strong>
                  <span className="meta-sep">·</span>
                  系统优先推荐主货源，但绝不自动选中；采购可自由选择任一已绑定货源。
                </div>
              </div>
            </section>
          )}

          <section className="panel sourcing-confirmed-panel" aria-label="当前已确认货源">
            <div className="panel-head">
              <h2 className="panel-title"><CheckCircleOutlined /> 采购人工确认的货源</h2>
              <span className="panel-hint">仅采购可确认；系统不会自动确认任何货源</span>
            </div>
            <div className="sourcing-confirmed-body">
              {data.confirmedSource ? (
                <>
                  <div className="sourcing-confirmed-main">
                    <div className="sourcing-confirmed-offer">
                      <strong>
                        <span className="mono">{data.confirmedSource.offerId}</span> · {data.confirmedSource.offerTitle}
                      </strong>
                      <span>
                        {data.confirmedSource.supplierName} · 列表价 ¥{data.confirmedSource.listPrice ?? '未提供'}
                        {' '}· 起订量 {data.confirmedSource.moqDisplay}
                      </span>
                      <span className="mini-note">
                        {formatDateTime(data.confirmedSource.confirmedAt)} · {data.confirmedSource.operatorName}
                        （{data.confirmedSource.roleLabel}）人工确认
                      </span>
                    </div>
                    <div className="sourcing-confirmed-tags">
                      <span className="pill pill-ok"><CheckCircleOutlined /> 当前已确认</span>
                      <DataSourceTag
                        kind={data.confirmedSource.dataSource}
                        label={data.confirmedSource.dataSourceLabel}
                      />
                    </div>
                  </div>
                  <p className="sourcing-confirmed-note">{data.confirmedSource.note}</p>
                </>
              ) : (
                <div className="empty-state">
                  <div className="empty-title">尚未人工确认货源</div>
                  <div className="empty-note">
                    系统优先推荐主货源，但绝不自动选中。推荐排序只是 AI 建议，请采购核对后点击任一货源的「确认此货源」。
                  </div>
                </div>
              )}
            </div>
          </section>

          <div className="sourcing-offer-list" aria-label="供应商货源比较列表">
            {data.offers.length > 0 ? (
              data.offers.map(renderOffer)
            ) : (
              <section className="panel">
                <div className="empty-state">
                  <div className="empty-title">该内部 SKU 暂未绑定 1688 货源</div>
                  <div className="empty-note">请在下方绑定真实 1688 货源，或到目录从真实货源创建新的内部 SKU。</div>
                </div>
              </section>
            )}
          </div>

          <section className="panel sourcing-bind-panel" aria-label="绑定其他真实货源">
            <div className="panel-head">
              <h2 className="panel-title"><PlusOutlined /> 为当前内部 SKU 绑定其他真实货源</h2>
              <span className="panel-hint">同一内部 SKU 可绑定多个真实 1688 货源；重复绑定返回明确错误</span>
            </div>
            <div className="sourcing-bind-form">
              <Input
                aria-label="要绑定的 1688 货源 ID"
                placeholder="输入真实 1688 平台商品 ID，例如 1055156460227"
                value={bindOfferId}
                onChange={(event) => {
                  setBindOfferId(event.target.value);
                  setBindError(null);
                }}
                onPressEnter={() => {
                  void handleBind();
                }}
                disabled={!canManage || binding}
                style={{ width: 320, maxWidth: '100%' }}
              />
              <Button
                type="primary"
                icon={<PlusOutlined />}
                loading={binding}
                disabled={!canManage || !bindOfferId.trim()}
                onClick={() => {
                  void handleBind();
                }}
              >
                绑定到当前 SKU
              </Button>
              <span className="mini-note">
                绑定只改变目录/货源关系并进入审计；不创建采购单，不修改库存、预付款、成本或退款。
                {!canManage && ` 只有采购可以绑定货源；当前角色「${me?.roleLabel}」无权操作。`}
              </span>
            </div>
            {bindError && (
              <div className="override-error sourcing-bind-error" role="alert">
                <WarningOutlined /> {bindError}
              </div>
            )}
          </section>

          <section className="panel notes-panel sourcing-notes" aria-label="数据口径与自动选择边界">
            <div className="panel-head">
              <h2 className="panel-title"><InfoCircleOutlined /> 数据口径与自动选择边界</h2>
              <span className="panel-hint">真实快照、内部模拟、AI 建议与人工确认分别标识</span>
            </div>
            <dl className="notes-list">
              {Object.entries(data.notes).map(([key, value]) => (
                <div key={key}>
                  <dt>{NOTE_LABELS[key] ?? key}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
          </section>
        </>
      )}
    </div>
  );
}

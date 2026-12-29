import { useEffect, useState } from 'react';
import { Button, Input, InputNumber, Popover } from 'antd';
import {
  AlertOutlined,
  ArrowRightOutlined,
  CalculatorOutlined,
  InfoCircleOutlined,
  LockOutlined,
} from '@ant-design/icons';
import { apiGet, apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  MeResponse,
  ReplenishmentOverrideResult,
  ReplenishmentSuggestion,
  ReplenishmentSuggestionList,
} from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

function SuggestionCard({
  item,
  operatorId,
  me,
  onUpdated,
}: {
  item: ReplenishmentSuggestion;
  operatorId: string;
  me: MeResponse;
  onUpdated: (suggestion: ReplenishmentSuggestion) => void;
}) {
  const canOverride = me.permissions.includes('REPLENISHMENT_OVERRIDE');
  const [quantity, setQuantity] = useState<number | null>(null);
  const [reason, setReason] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [formError, setFormError] = useState<ApiRequestError | null>(null);
  const [formSuccess, setFormSuccess] = useState<string | null>(null);

  useEffect(() => {
    setQuantity(null);
    setReason('');
    setFormError(null);
    setFormSuccess(null);
  }, [operatorId, item.skuCode]);

  const handleSubmit = async () => {
    if (!canOverride || submitting) {
      return;
    }
    setSubmitting(true);
    setFormError(null);
    setFormSuccess(null);
    try {
      const result = await apiPost<ReplenishmentOverrideResult>(
        `/api/replenishment/suggestions/${encodeURIComponent(item.skuCode)}/override`,
        operatorId,
        { quantity, reason },
      );
      onUpdated(result.suggestion);
      setQuantity(null);
      setReason('');
      setFormSuccess(result.message);
    } catch (error) {
      setFormError(asApiError(error));
    } finally {
      setSubmitting(false);
    }
  };

  const inputs = item.inputs;

  return (
    <section className="panel replenishment-card" aria-label={`补货建议 ${item.skuCode}`}>
      <div className="replenishment-head">
        <div className="replenishment-ident">
          <div className="product-thumb replenishment-thumb">
            <ProductImage
              compact
              src={item.product.imagePath}
              alt={item.product.skuName}
              cached={item.product.imageCached}
            />
          </div>
          <div className="product-info">
            <div className="product-tags">
              {item.isMainSku && <span className="pill pill-amber">主推 SKU</span>}
              <DataSourceTag kind="INTERNAL_CATALOG" />
              <DataSourceTag kind={item.product.dataSource} label={item.product.dataSourceLabel} />
              <DataSourceTag kind={item.dataSource} label={item.dataSourceLabel} />
              <span className={`pill ${item.needsReplenishment ? 'pill-danger' : 'pill-ghost'}`}>
                {item.alertLabel}
              </span>
            </div>
            <h2 className="replenishment-title">{item.skuName}</h2>
            <div className="product-meta">
              <span className="mono">{item.skuCode}</span>
              <span className="meta-sep">·</span>
              <span>
                主货源 <span className="mono">{item.product.primaryOfferId}</span>
              </span>
              <span className="meta-sep">·</span>
              <span>仅监控中的内部 SKU 进入补货告警</span>
            </div>
          </div>
        </div>
        <div className="replenishment-result" role="group" aria-label="补货建议结果">
          <div className="result-label">
            {item.override ? '当前生效数量（采购覆盖）' : '建议补货数量'}
          </div>
          <div className="result-value">
            {item.effectiveQuantity}
            <small> 个</small>
          </div>
          <div className="result-sub">
            {item.override
              ? `原建议 ${item.suggestion} 个 · 已覆盖`
              : `按公式计算为 ${item.suggestion} 个`}
          </div>
        </div>
      </div>

      <div className="replenishment-section-head">
        <h3 className="replenishment-block-title">
          <CalculatorOutlined />
          公式输入（全部为服务端计算值）
        </h3>
        <span className="panel-hint">
          最近 {item.salesWindow.fromDate} 至 {item.salesWindow.toDate}（Asia/Shanghai，不含当日）
        </span>
      </div>
      <div className="formula-inputs" role="group" aria-label="补货公式输入">
        <div className="formula-input" role="group" aria-label={`最近 ${inputs.salesWindowDays} 个完整日模拟销量`}>
          <span className="formula-input-label">
            最近 {inputs.salesWindowDays} 个完整日模拟销量
          </span>
          <strong>{inputs.salesTotal} 个</strong>
          <small>不含当日；不排除断货日（含 0 销量日）</small>
        </div>
        <div className="formula-input" role="group" aria-label="日均销量">
          <span className="formula-input-label">日均销量</span>
          <strong>{inputs.averageDailySales} 个 / 天</strong>
          <small>{inputs.averageDailySalesBasis}</small>
        </div>
        <div className="formula-input" role="group" aria-label="交期天数（内部模拟）">
          <span className="formula-input-label">交期天数（内部模拟）</span>
          <strong>{inputs.leadTimeDays} 天</strong>
          <small>内部演示配置，不是 1688 平台字段</small>
        </div>
        <div className="formula-input" role="group" aria-label="覆盖天数（内部模拟）">
          <span className="formula-input-label">覆盖天数（内部模拟）</span>
          <strong>{inputs.coverageDays} 天</strong>
          <small>内部演示配置，不是 1688 平台字段</small>
        </div>
        <div className="formula-input" role="group" aria-label="可卖库存（全仓）">
          <span className="formula-input-label">可卖库存（全仓）</span>
          <strong>{inputs.sellableStock} 个</strong>
          <small>只统计已上架的 SELLABLE 库存桶；在途、实收、待上架、残次品不计入</small>
        </div>
        <div className="formula-input" role="group" aria-label="已采购未验收入库数量">
          <span className="formula-input-label">已采购未验收入库数量</span>
          <strong>{inputs.incomingNotAccepted} 个</strong>
          <small>未关闭采购单中尚未验收合格且未被残次或取消扣除的预期入库数量；由服务端计算</small>
        </div>
        <div className="formula-input formula-input-target" role="group" aria-label="目标库存（ceil 日均 ×（交期 + 覆盖））">
          <span className="formula-input-label">目标库存（ceil 日均 ×（交期 + 覆盖））</span>
          <strong>{inputs.targetInventory} 个</strong>
          <small>{inputs.targetInventoryBasis}</small>
        </div>
      </div>

      <div className="replenishment-formula" role="group" aria-label="补货公式">
        <div className="formula-caption">
          <AlertOutlined /> 公式与展开计算
        </div>
        <code className="formula-code">{item.formula}</code>
        <div className="formula-expanded">{item.formulaExpanded}</div>
        <div className="formula-basis">
          <span>
            内部模拟交期 {inputs.leadTimeDays} 天 + 内部模拟覆盖 {inputs.coverageDays} 天；两者均为内部演示配置，不是 1688 平台字段。
          </span>
          <span>
            可卖库存 {inputs.sellableStock} 个（全仓 SELLABLE 桶合计），已采购未验收入库数量 {inputs.incomingNotAccepted} 个。
          </span>
          <span>
            最近 {inputs.salesWindowDays} 个完整日总销量 {inputs.salesTotal} 个，日均 {inputs.averageDailySales} 个（{inputs.averageDailySalesBasis}），不排除断货日。
          </span>
        </div>
        <ul className="formula-notes">
          {Object.entries(item.notes).map(([key, value]) => (
            <li key={key}>{value}</li>
          ))}
        </ul>
      </div>

      <div className="replenishment-override">
        <div className="override-head-row">
          <h3 className="replenishment-block-title">
            <LockOutlined />
            采购覆盖补货数量
          </h3>
          <span className="panel-hint">
            仅采购可写；提交必须填写原因并进入审计；不会自动生成采购单，也不修改销量、库存或既有采购单。
          </span>
        </div>

        {item.override && (
          <div className="override-current" role="group" aria-label="当前补货覆盖">
            <div className="override-current-head">
              <span className="pill pill-amber">当前覆盖生效</span>
              <span className="mini-note">
                {formatDateTime(item.override.createdAt)} · {item.override.operatorName}（{item.override.roleLabel}）
              </span>
              <DataSourceTag kind={item.override.dataSource} label={item.override.dataSourceLabel} />
            </div>
            <div className="override-flow">
              <span>
                原建议 <strong>{item.override.originalSuggestion}</strong> 个
              </span>
              <ArrowRightOutlined />
              <span>
                新数量 <strong>{item.override.quantity}</strong> 个
              </span>
            </div>
            <div className="override-reason">覆盖原因：{item.override.reason}</div>
          </div>
        )}

        {!canOverride && (
          <div className="readonly-notice" role="note" aria-label="只读或无权提示">
            <LockOutlined />
            <span>
              当前角色「{me.roleLabel}」{me.readOnly ? '为只读角色' : '无权修改补货数量'}；
              只有采购可以修改补货数量并填写原因。
            </span>
          </div>
        )}
        {formError && (
          <div className="override-error" role="alert">
            {formError.message}（{formError.code}）
          </div>
        )}
        {formSuccess && (
          <div className="override-success" role="status">
            {formSuccess}
          </div>
        )}

        <div className="override-form">
          <label className="override-field">
            <span>覆盖补货数量（正整数）</span>
            <InputNumber
              aria-label="覆盖补货数量"
              value={quantity}
              onChange={(value) => setQuantity(typeof value === 'number' ? value : null)}
              disabled={!canOverride}
              placeholder={String(item.effectiveQuantity)}
              style={{ width: '100%' }}
            />
          </label>
          <label className="override-field override-reason-field">
            <span>覆盖原因（必填）</span>
            <Input.TextArea
              aria-label="覆盖原因"
              value={reason}
              onChange={(event) => setReason(event.target.value)}
              disabled={!canOverride}
              placeholder="说明为什么修改建议数量，例如：下周促销备货，按运营计划上调。"
              autoSize={{ minRows: 1, maxRows: 3 }}
              maxLength={300}
              showCount
            />
          </label>
          <div className="override-actions">
            <Button
              type="primary"
              onClick={() => {
                void handleSubmit();
              }}
              loading={submitting}
              disabled={!canOverride}
            >
              提交覆盖数量
            </Button>
            <span className="mini-note">
              提交后：原建议、新数量与原因写入审计；覆盖只用于后续创建采购单，不修改销量、库存或既有采购单，也不自动生成采购单。
            </span>
          </div>
        </div>
      </div>
    </section>
  );
}

/**
 * 采购补货建议页：展示主内部 SKU 的补货建议 100、完整公式输入/展开计算、来源标识，
 * 并允许采购覆盖数量（必须填写原因并进入审计）；补货建议只是建议，不自动生成采购单。
 */
export default function ReplenishmentPage() {
  const { me, operatorId } = useOperator();
  const [data, setData] = useState<ReplenishmentSuggestionList | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<ReplenishmentSuggestionList>('/api/replenishment/suggestions', operatorId)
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

  const updateSuggestion = (suggestion: ReplenishmentSuggestion) => {
    setData((previous) => {
      if (!previous) {
        return previous;
      }
      return {
        ...previous,
        items: previous.items.map((item) => (
          item.skuCode === suggestion.skuCode ? suggestion : item
        )),
      };
    });
  };

  const pageHead = (
    <div className="page-head">
      <div>
        <div className="page-eyebrow">补货建议 · 内部模拟数据 · 仅采购可覆盖</div>
        <h1 className="page-title">补货建议</h1>
        <p className="page-subtitle">
          基于最近 7 个完整日模拟销量、内部模拟交期与覆盖天数计算；仅主内部 SKU 进入当前补货告警。
          补货建议只是建议，不会自动生成采购单，也不修改销量、库存或既有采购单。
        </p>
      </div>
      {data && (
        <div className="page-actions">
          <Popover
            title="数据口径：五类数据来源"
            trigger="click"
            content={<DataSourceLegend items={data.dataSourceLegend} />}
          >
            <Button icon={<InfoCircleOutlined />}>数据口径说明</Button>
          </Popover>
        </div>
      )}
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

  if (!data || !me || !operatorId) {
    return (
      <div className="page">
        {pageHead}
        <LoadingBlock text="正在读取补货建议与公式依据…" />
      </div>
    );
  }

  return (
    <div className="page">
      {pageHead}

      {data.items.length === 0 ? (
        <div className="panel">
          <div className="empty-state">
            <div className="empty-title">当前没有监控中的补货建议</div>
            <div className="empty-note">只有配置了启用补货策略的内部 SKU 才会进入当前补货告警。</div>
          </div>
        </div>
      ) : (
        data.items.map((item) => (
          <SuggestionCard
            key={item.skuCode}
            item={item}
            operatorId={operatorId}
            me={me}
            onUpdated={updateSuggestion}
          />
        ))
      )}

      <div className="panel replenishment-scope-note">
        <p>{data.notes.scope}</p>
        <p>
          数据来源：销量、交期、覆盖天数、库存与补货建议均为内部模拟数据；内部 SKU 名称与图片来自内部目录主数据与真实 1688 快照。
          补货建议不自动生成采购单。
        </p>
      </div>
    </div>
  );
}

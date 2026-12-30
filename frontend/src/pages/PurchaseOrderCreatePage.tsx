import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Button, Checkbox, InputNumber, Popover } from 'antd';
import {
  ArrowLeftOutlined,
  DeleteOutlined,
  InfoCircleOutlined,
  LockOutlined,
  PlusOutlined,
  SwapOutlined,
} from '@ant-design/icons';
import { apiGet, apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  PurchaseOrderConfirmedSourceOption,
  PurchaseOrderCreationOptions,
  PurchaseOrderCreationResult,
  PurchaseOrderWarehouseOption,
} from '../api/types';
import { DataSourceLegend } from '../components/DataSourceLegend';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { ProductImage } from '../components/ProductImage';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

interface DraftLine {
  key: number;
  skuCode: string;
  offerId: string;
  quantity: number | null;
  moqAck: boolean;
  allocations: Record<string, number | null>;
}

const sourceKeyOf = (source: { skuCode: string; offerId: string }) => `${source.skuCode}::${source.offerId}`;

function defaultAllocations(
  quantity: number | null,
  warehouses: PurchaseOrderWarehouseOption[],
): Record<string, number | null> {
  const result: Record<string, number | null> = {};
  warehouses.forEach((warehouse) => {
    result[warehouse.warehouseId] = null;
  });
  if (quantity == null || quantity <= 0 || warehouses.length === 0) {
    return result;
  }
  if (warehouses.length === 1) {
    result[warehouses[0].warehouseId] = quantity;
    return result;
  }
  const half = Math.floor(quantity / 2);
  result[warehouses[0].warehouseId] = half;
  result[warehouses[1].warehouseId] = quantity - half;
  return result;
}

function defaultQuantity(source: PurchaseOrderConfirmedSourceOption): number {
  if (source.replenishment?.monitored) {
    return source.replenishment.effectiveQuantity;
  }
  if (source.moq && source.moq.quantity != null) {
    return source.moq.quantity;
  }
  return 1;
}

/**
 * T5 创建采购单：从 T3 已人工确认的真实货源与 T4 补货建议/覆盖数量创建采购单。
 * 页面只提交内部 SKU、货源、数量、起订量缺失确认与仓库分配；单价、金额与数量链结果全部由服务端计算。
 */
export default function PurchaseOrderCreatePage() {
  const { me, operatorId } = useOperator();
  const navigate = useNavigate();
  const [options, setOptions] = useState<PurchaseOrderCreationOptions | null>(null);
  const [loadError, setLoadError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);
  const [lines, setLines] = useState<DraftLine[]>([]);
  const [formError, setFormError] = useState<ApiRequestError | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const nextKey = useRef(1);

  const canCreate = me?.permissions.includes('PURCHASE_ORDER_CREATE') === true;

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setLoadError(null);
    setFormError(null);
    apiGet<PurchaseOrderCreationOptions>('/api/purchase-orders/creation-options', operatorId)
      .then((result) => {
        if (cancelled) {
          return;
        }
        setOptions(result);
        const eligible = result.confirmedSources.filter((source) => source.eligible);
        const preferred = eligible.find(
          (source) => source.skuCode === 'SKU-0001' && source.offerId === '962583634459',
        ) ?? eligible[0];
        setLines(preferred ? [makeDraftLine(preferred, result.warehouses, nextKey)] : []);
      })
      .catch((requestError: unknown) => {
        if (!cancelled) {
          setLoadError(asApiError(requestError));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [operatorId, reloadTick]);

  const eligibleSources = useMemo(
    () => (options ? options.confirmedSources.filter((source) => source.eligible) : []),
    [options],
  );
  const ineligibleSources = useMemo(
    () => (options ? options.confirmedSources.filter((source) => !source.eligible) : []),
    [options],
  );

  const findSource = (line: DraftLine): PurchaseOrderConfirmedSourceOption | undefined =>
    options?.confirmedSources.find(
      (source) => source.skuCode === line.skuCode && source.offerId === line.offerId,
    );

  const firstSource = lines.length > 0 ? findSource(lines[0]) : undefined;
  const lockedSupplierId = firstSource?.supplierId ?? null;
  const supplierName = firstSource?.supplierName ?? null;

  const availableSourcesFor = (index: number): PurchaseOrderConfirmedSourceOption[] => {
    if (!options) {
      return [];
    }
    const usedByOthers = new Set(
      lines
        .filter((_, lineIndex) => lineIndex !== index)
        .map((line) => `${line.skuCode}::${line.offerId}`),
    );
    return eligibleSources.filter((source) => {
      // 第一行可自由改选任意已确认货源；若供应商变化，会清空其他行以维持“一张采购单一个供应商”。
      // 其余行只能选择与第一行同一供应商的已确认货源。
      if (index > 0 && (!lockedSupplierId || source.supplierId !== lockedSupplierId)) {
        return false;
      }
      return !usedByOthers.has(sourceKeyOf(source));
    });
  };

  const canAddLine = useMemo(() => {
    if (!options || !lockedSupplierId) {
      return false;
    }
    const used = new Set(lines.map((line) => `${line.skuCode}::${line.offerId}`));
    return eligibleSources.some(
      (source) => source.supplierId === lockedSupplierId && !used.has(sourceKeyOf(source)),
    );
  }, [options, eligibleSources, lines, lockedSupplierId]);

  const updateLine = (key: number, updater: (line: DraftLine) => DraftLine) => {
    setLines((previous) => previous.map((line) => (line.key === key ? updater(line) : line)));
  };

  const handleSourceChange = (index: number, nextSourceKey: string) => {
    const nextSource = options?.confirmedSources.find(
      (source) => sourceKeyOf(source) === nextSourceKey,
    );
    if (!nextSource || !options) {
      return;
    }
    const nextDraft = makeDraftLine(nextSource, options.warehouses, nextKey);
    setLines((previous) => {
      const current = previous[index];
      const replaced = { ...nextDraft, key: current.key };
      if (index === 0) {
        const changedSupplier = nextSource.supplierId !== firstSource?.supplierId;
        return changedSupplier ? [replaced] : previous.map((line, i) => (i === index ? replaced : line));
      }
      return previous.map((line, i) => (i === index ? replaced : line));
    });
    setFormError(null);
  };

  const addLine = () => {
    if (!options || !lockedSupplierId) {
      return;
    }
    const used = new Set(lines.map((line) => `${line.skuCode}::${line.offerId}`));
    const nextSource = eligibleSources.find(
      (source) => source.supplierId === lockedSupplierId && !used.has(sourceKeyOf(source)),
    );
    if (!nextSource) {
      return;
    }
    setLines((previous) => [...previous, makeDraftLine(nextSource, options.warehouses, nextKey)]);
  };

  const removeLine = (index: number) => {
    setLines((previous) => (previous.length <= 1 ? previous : previous.filter((_, i) => i !== index)));
  };

  const handleSubmit = async () => {
    if (!canCreate || submitting || !options || lines.length === 0) {
      return;
    }
    setSubmitting(true);
    setFormError(null);
    try {
      const payload = {
        supplierId: lockedSupplierId ?? undefined,
        lines: lines.map((line) => ({
          skuCode: line.skuCode,
          offerId: line.offerId,
          quantity: line.quantity,
          moqMissingAcknowledged: line.moqAck,
          allocations: options.warehouses
            .map((warehouse) => ({
              warehouseId: warehouse.warehouseId,
              quantity: line.allocations[warehouse.warehouseId],
            }))
            .filter(
              (allocation): allocation is { warehouseId: string; quantity: number } =>
                typeof allocation.quantity === 'number' && allocation.quantity > 0,
            ),
        })),
      };
      const result = await apiPost<PurchaseOrderCreationResult>(
        '/api/purchase-orders',
        operatorId,
        payload,
      );
      navigate(`/purchase-orders/${encodeURIComponent(result.purchaseOrder.purchaseOrderId)}`, {
        state: { createdMessage: result.message },
      });
    } catch (requestError) {
      setFormError(asApiError(requestError));
    } finally {
      setSubmitting(false);
    }
  };

  const pageHead = (
    <div className="page-head">
      <div>
        <div className="page-eyebrow">创建采购单 · 已人工确认货源 + T4 补货建议/覆盖 · 仅采购可写</div>
        <h1 className="page-title">创建采购单</h1>
        <p className="page-subtitle">
          使用采购已人工确认的真实 1688 货源与 T4 补货建议（或覆盖数量及原因）创建采购单。
          单价由货源快照冻结、总额由服务端按十进制两位小数计算；每个采购行的仓库分配之和必须等于下单数量。
          创建采购单不会创建 1688 平台订单、预付款、库存、验收或财务记录。
        </p>
        <div className="page-crumbs">
          <Link to="/purchase-orders">
            <ArrowLeftOutlined /> 返回采购单列表
          </Link>
          <span className="meta-sep">·</span>
          <Link to="/replenishment">
            <SwapOutlined /> 补货建议与数量覆盖
          </Link>
        </div>
      </div>
      {options && (
        <div className="page-actions">
          <Popover
            title="数据口径：五类数据来源"
            trigger="click"
            content={<DataSourceLegend items={options.dataSourceLegend} />}
          >
            <Button icon={<InfoCircleOutlined />}>数据口径说明</Button>
          </Popover>
        </div>
      )}
    </div>
  );

  if (loadError && !options) {
    return (
      <div className="page">
        {pageHead}
        <ErrorBlock error={loadError} onRetry={() => setReloadTick((tick) => tick + 1)} />
      </div>
    );
  }

  if (!options || !me || !operatorId) {
    return (
      <div className="page">
        {pageHead}
        <LoadingBlock text="正在读取已确认货源、补货建议与仓库分配选项…" />
      </div>
    );
  }

  return (
    <div className="page">
      {pageHead}

      {!canCreate && (
        <div className="readonly-notice po-readonly-note" role="note" aria-label="只读或无权提示">
          <LockOutlined />
          <span>
            只有采购可以创建采购单；当前角色「{me.roleLabel}」{me.readOnly ? '为只读角色' : '无权创建采购单'}。
            表单为只读展示，不能提交。
          </span>
        </div>
      )}

      {eligibleSources.length === 0 ? (
        <section className="panel" aria-label="暂无可创建货源">
          <div className="empty-state">
            <div className="empty-title">暂无可创建采购单的已确认货源</div>
            <div className="empty-note">
              采购需先在“供应商比较”页人工确认真实 1688 货源（系统不会自动选择货源）；
              若补货生效数量为 0，请先在补货建议页覆盖数量并填写原因。
            </div>
            <div className="po-empty-actions">
              <Link className="ant-btn ant-btn-primary po-create-link" to="/sourcing">
                <SwapOutlined />
                <span>去供应商比较页人工确认货源</span>
              </Link>
              <Link className="ant-btn po-create-link" to="/replenishment">
                <span>去补货建议页覆盖数量</span>
              </Link>
            </div>
          </div>
          {ineligibleSources.length > 0 && (
            <div
              className="po-ineligible-list"
              role="region"
              aria-label="已确认但暂不可用于新采购的货源"
            >
              <h3 className="po-subtitle">已确认但暂不可用于新采购的货源</h3>
              <ul>
                {ineligibleSources.map((source) => (
                  <li key={sourceKeyOf(source)}>
                    <span className="mono">{source.skuCode}</span> · 货源{' '}
                    <span className="mono">{source.offerId}</span>：{source.unavailableReason}
                  </li>
                ))}
              </ul>
            </div>
          )}
        </section>
      ) : (
        <>
          <section className="panel po-supplier-bar" aria-label="采购单供应商与提交边界">
            <div className="po-supplier-head">
              <div className="stack-cell">
                <span className="po-meta-label">本单供应商（一张采购单只对应一个供应商）</span>
                <strong className="po-supplier-name">{supplierName ?? '—'}</strong>
                <span className="mini-note mono">{lockedSupplierId ?? '—'}</span>
              </div>
              <div className="po-supplier-tags">
                <span className="pill pill-amber">阶段：待模拟下单</span>
                <span className="pill pill-ghost">仅采购可创建</span>
              </div>
            </div>
            <p className="po-hint-text">
              所有采购行只能选择同一供应商的已确认货源；一张采购单可包含一个或多个采购行，不同供应商请分别创建采购单。
              添加多个采购行时，货源下拉只显示同一供应商的其他已确认货源。
            </p>
            <p className="po-hint-text">
              提交只写采购单、采购行、仓库分配与审计事件；不创建 1688 平台订单、预付款、库存、验收或财务记录。
              当前客户端的单价/总金额/数量链结果不会被服务端接受，客户端也不能修改冻结单价。
            </p>
          </section>

          {lines.map((line, index) => {
            const source = findSource(line);
            if (!source) {
              return null;
            }
            const replenishment = source.replenishment;
            const monitored = replenishment.monitored;
            const override = replenishment.override;
            const allocatedSum = options.warehouses.reduce(
              (sum, warehouse) => sum + (line.allocations[warehouse.warehouseId] ?? 0),
              0,
            );
            const sourceOptions = availableSourcesFor(index);
            const hasCurrent = sourceOptions.some(
              (candidate) => sourceKeyOf(candidate) === sourceKeyOf(source),
            );
            const selectOptions = hasCurrent ? sourceOptions : [source, ...sourceOptions];
            return (
              <article
                className="panel po-line-form-card"
                key={line.key}
                aria-label={`采购行 #${index + 1} 表单 ${source.skuCode} ${source.offerId}`}
              >
                <div className="po-line-head">
                  <h2 className="panel-title">采购行 #{index + 1}</h2>
                  <div className="po-line-head-actions">
                    <DataSourceTag kind="REAL_1688_SNAPSHOT" />
                    <span className="pill pill-ghost">数量来源：{source.replenishment.monitored
                      ? (override ? '采购覆盖' : '补货建议')
                      : '手工数量'}</span>
                    {lines.length > 1 && (
                      <Button
                        size="small"
                        icon={<DeleteOutlined />}
                        disabled={!canCreate}
                        onClick={() => removeLine(index)}
                      >
                        移除采购行
                      </Button>
                    )}
                  </div>
                </div>

                <div className="po-form-grid">
                  <label className="po-field po-field-wide">
                    <span>内部 SKU / 已确认货源（人工确认，不自动选择）</span>
                    <select
                      className="po-select"
                      aria-label={`第 ${index + 1} 行货源`}
                      value={sourceKeyOf(source)}
                      disabled={!canCreate}
                      onChange={(event) => handleSourceChange(index, event.target.value)}
                    >
                      {selectOptions.map((candidate) => (
                        <option key={sourceKeyOf(candidate)} value={sourceKeyOf(candidate)}>
                          {candidate.skuCode} · {candidate.offerTitle}（{candidate.offerId}）
                        </option>
                      ))}
                    </select>
                    <span className="mini-note">
                      来源：采购人工确认（{source.confirmedBy} · {formatDateTime(source.confirmedAt)}）；未确认货源不会被列出或接受。
                    </span>
                  </label>
                </div>

                <div className="po-line-form-body">
                  <div className="po-line-thumb">
                    <ProductImage
                      src={source.imagePath}
                      alt={source.offerTitle ?? source.skuCode}
                      cached={source.imageCached}
                    />
                  </div>
                  <div className="po-line-form-main">
                    <div className="po-offer-line">
                      <strong className="po-sku-name">{source.skuName}</strong>
                      <span className="mono">{source.skuCode}</span>
                      <span className="meta-sep">·</span>
                      <Link to={`/catalog/offers/${encodeURIComponent(source.offerId)}`} className="mono">
                        货源 {source.offerId}
                      </Link>
                      {source.sourceUrl && (
                        <>
                          <span className="meta-sep">·</span>
                          <a href={source.sourceUrl} target="_blank" rel="noreferrer">
                            1688 原始链接
                          </a>
                        </>
                      )}
                    </div>
                    <div className="offer-title po-offer-title">{source.offerTitle}</div>

                    <div className="po-meta-grid">
                      <div className="po-meta-item">
                        <span className="po-meta-label">供应商（冻结）</span>
                        <strong>{source.supplierName}</strong>
                        <span className="mini-note mono">{source.supplierId}</span>
                      </div>
                      <div className="po-meta-item">
                        <span className="po-meta-label">冻结单价（来自货源快照，不可修改）</span>
                        <strong className="mono po-price">¥{source.unitPrice ?? '—'}</strong>
                        <span className="mini-note">列表展示价，未在详情页复核；客户端不能改写</span>
                      </div>
                      <div className="po-meta-item">
                        <span className="po-meta-label">起订量</span>
                        <strong>{source.moq?.missing ? '平台列表未展示' : (source.moq?.label ?? '—')}</strong>
                        {source.moq?.missing && (
                          <span className="mini-note">原始文案：{source.moq?.text ?? '—'}；不推定数字、不用价格补齐</span>
                        )}
                        {source.moq?.note && <span className="mini-note">{source.moq.note}</span>}
                      </div>
                      <div className="po-meta-item">
                        <span className="po-meta-label">来源快照（创建时冻结）</span>
                        <strong>真实 1688 快照</strong>
                        <span className="mini-note">
                          快照 {source.sourceSnapshot?.snapshotId ?? '—'} · 采集 {source.sourceSnapshot?.capturedAt ?? '—'}
                        </span>
                        <span className="mini-note">
                          原始页 {source.sourceSnapshot?.rawFile ?? '—'}
                        </span>
                      </div>
                    </div>

                    {source.moq?.missing && (
                      <div className="po-moq-warning" role="note">
                        <Checkbox
                          aria-label={`第 ${index + 1} 行确认：平台列表未展示起订量`}
                          checked={line.moqAck}
                          disabled={!canCreate}
                          onChange={(event) =>
                            updateLine(line.key, (current) => ({
                              ...current,
                              moqAck: event.target.checked,
                            }))
                          }
                        >
                          我已确认：平台列表未展示起订量（列表未展示，不视为满足）
                        </Checkbox>
                        <span className="mini-note">
                          起订量缺失时必须显式确认“列表未展示起订量”才能继续；不推定数字、不用价格补齐。
                        </span>
                      </div>
                    )}

                    <div className="po-qty-block">
                      <div className="po-field">
                        <span>采购数量（正整数）</span>
                        <InputNumber
                          aria-label={`第 ${index + 1} 行采购数量`}
                          min={1}
                          precision={0}
                          value={line.quantity}
                          disabled={!canCreate || monitored}
                          onChange={(value) =>
                            updateLine(line.key, (current) => ({
                              ...current,
                              quantity: typeof value === 'number' ? value : null,
                              allocations: defaultAllocations(
                                typeof value === 'number' ? value : null,
                                options.warehouses,
                              ),
                            }))
                          }
                          style={{ width: '100%' }}
                        />
                        {monitored ? (
                          <span className="mini-note">
                            数量来自 T4 服务端补货生效数量：{replenishment.effectiveQuantity} 个（
                            {override
                              ? `采购覆盖，原建议 ${override.originalSuggestion} → 覆盖 ${override.quantity}`
                              : `补货建议 ${replenishment.suggestion}`}
                            ）。如需调整，请先到 <Link to="/replenishment">补货建议页</Link> 覆盖数量并填写原因。
                          </span>
                        ) : (
                          <span className="mini-note">
                            该内部 SKU 未纳入补货告警，按手工数量创建；数量必须为正整数并满足起订量。
                          </span>
                        )}
                      </div>

                      {override && (
                        <div className="po-reason" role="note" aria-label={`第 ${index + 1} 行补货覆盖原因`}>
                          <span>采购覆盖原因：</span>
                          <strong>{override.reason}</strong>
                          <span className="mini-note">
                            原建议 {override.originalSuggestion} 个 → 覆盖 {override.quantity} 个；{override.operatorName}（
                            {override.roleLabel}）· {formatDateTime(override.createdAt)}；原因随采购单保留并进入审计。
                          </span>
                        </div>
                      )}

                      {!monitored && replenishment.note && (
                        <p className="mini-note po-replenishment-note">{replenishment.note}</p>
                      )}
                    </div>

                    <div className="po-alloc-form" role="group" aria-label={`第 ${index + 1} 行仓库分配`}>
                      <h3 className="po-subtitle">仓库分配（各仓之和必须等于下单数量）</h3>
                      <div className="po-alloc-inputs">
                        {options.warehouses.map((warehouse) => (
                          <label className="po-field" key={warehouse.warehouseId}>
                            <span>{warehouse.warehouseName}分配数量</span>
                            <InputNumber
                              aria-label={`第 ${index + 1} 行${warehouse.warehouseName}分配数量`}
                              min={0}
                              precision={0}
                              value={line.allocations[warehouse.warehouseId] ?? null}
                              disabled={!canCreate}
                              onChange={(value) =>
                                updateLine(line.key, (current) => ({
                                  ...current,
                                  allocations: {
                                    ...current.allocations,
                                    [warehouse.warehouseId]:
                                      typeof value === 'number' ? value : null,
                                  },
                                }))
                              }
                              style={{ width: '100%' }}
                            />
                            <span className="mini-note mono">{warehouse.warehouseId}</span>
                          </label>
                        ))}
                        <div className="po-alloc-status" role="status">
                          <span>
                            已分配 <strong>{allocatedSum}</strong> / 下单量{' '}
                            <strong>{line.quantity ?? '—'}</strong> 个
                          </span>
                          {line.quantity != null && allocatedSum !== line.quantity && (
                            <span className="po-warning">各仓分配之和必须等于下单数量（由服务端校验）</span>
                          )}
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </article>
            );
          })}

          {formError && (
            <div className="override-error po-submit-error" role="alert">
              {formError.message}（{formError.code}）
            </div>
          )}

          <div className="po-create-actions">
            <Button
              icon={<PlusOutlined />}
              onClick={addLine}
              disabled={!canCreate || !canAddLine || submitting}
              title={
                canAddLine
                  ? '添加一个同一供应商的采购行'
                  : '没有同一供应商的其他已确认货源可添加'
              }
            >
              添加采购行
            </Button>
            <Button
              type="primary"
              onClick={() => {
                void handleSubmit();
              }}
              loading={submitting}
              disabled={!canCreate || submitting || lines.length === 0}
            >
              创建采购单
            </Button>
            <span className="mini-note">
              提交后由服务端校验已确认货源、起订量、数量、仓库分配合计、供应商一致性与 T4 补货生效数量；
              任何非法输入都会被拒绝且不落采购单。单价与总金额只由服务端冻结/计算。
            </span>
          </div>

          <div className="panel po-scope-note">
            <p>{options.notes.supplier}</p>
            <p>{options.notes.replenishment}</p>
            <p>{options.notes.boundary}</p>
          </div>
        </>
      )}
    </div>
  );
}

function makeDraftLine(
  source: PurchaseOrderConfirmedSourceOption,
  warehouses: PurchaseOrderWarehouseOption[],
  nextKey: { current: number },
): DraftLine {
  const key = nextKey.current;
  nextKey.current += 1;
  const quantity = defaultQuantity(source);
  return {
    key,
    skuCode: source.skuCode,
    offerId: source.offerId,
    quantity,
    moqAck: false,
    allocations: defaultAllocations(quantity, warehouses),
  };
}

import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Button, Input, Pagination, Select } from 'antd';
import { FilterOutlined, HistoryOutlined, ReloadOutlined } from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { TimelinePage as TimelinePageData } from '../api/types';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { TimelineList } from '../components/TimelineList';
import { useOperator } from '../context/OperatorContext';

const PAGE_SIZE = 20;

const ROLE_OPTIONS = [
  { value: '', label: '全部角色' },
  { value: 'OWNER', label: '老板（OWNER）' },
  { value: 'PURCHASER', label: '采购（PURCHASER）' },
  { value: 'WAREHOUSE', label: '仓库（WAREHOUSE）' },
  { value: 'FINANCE', label: '财务（FINANCE）' },
  { value: 'STORE', label: '店铺（STORE）' },
];

const OBJECT_TYPE_OPTIONS = [
  { value: '', label: '全部对象' },
  { value: 'PURCHASE_ORDER', label: '采购单（PURCHASE_ORDER）' },
  { value: 'SHIPMENT_BATCH', label: '发货批次（SHIPMENT_BATCH）' },
  { value: 'DISCREPANCY_ITEM', label: '差异事项（DISCREPANCY_ITEM）' },
  { value: 'INTERNAL_SKU', label: '内部 SKU（INTERNAL_SKU）' },
  { value: 'STORE', label: '模拟店铺（STORE）' },
  { value: 'IMAGE_UPLOAD', label: '以图找货上传（IMAGE_UPLOAD）' },
  { value: 'API_REQUEST', label: 'API 请求（API_REQUEST）' },
  { value: 'SNAPSHOT', label: '货源快照（SNAPSHOT）' },
];

/**
 * T13 全局统一时间线：与采购单详情内时间线读取同一张审计事件表、使用同一个服务端事件模型。
 * 可按角色与对象过滤，过滤只缩小显示范围、不隐藏核心事实；所有角色只读查看同一组事件。
 */
export default function TimelinePage() {
  const { operatorId } = useOperator();
  const [searchParams, setSearchParams] = useSearchParams();
  const role = searchParams.get('role') ?? '';
  const objectType = searchParams.get('objectType') ?? '';
  const objectId = searchParams.get('objectId') ?? '';
  const action = searchParams.get('action') ?? '';
  const purchaseOrderId = searchParams.get('purchaseOrderId') ?? '';
  const page = Math.max(1, Number(searchParams.get('page') ?? '1') || 1);

  const [roleInput, setRoleInput] = useState(role);
  const [objectTypeInput, setObjectTypeInput] = useState(objectType);
  const [objectIdInput, setObjectIdInput] = useState(objectId);
  const [actionInput, setActionInput] = useState(action);
  const [purchaseOrderInput, setPurchaseOrderInput] = useState(purchaseOrderId);

  const [data, setData] = useState<TimelinePageData | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    setRoleInput(role);
    setObjectTypeInput(objectType);
    setObjectIdInput(objectId);
    setActionInput(action);
    setPurchaseOrderInput(purchaseOrderId);
  }, [role, objectType, objectId, action, purchaseOrderId]);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<TimelinePageData>('/api/timeline', operatorId, {
      page,
      size: PAGE_SIZE,
      role: role || undefined,
      objectType: objectType || undefined,
      objectId: objectId || undefined,
      action: action || undefined,
      purchaseOrderId: purchaseOrderId || undefined,
    })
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
  }, [operatorId, page, role, objectType, objectId, action, purchaseOrderId, reloadTick]);

  function applyFilters() {
    const next = new URLSearchParams();
    if (roleInput) {
      next.set('role', roleInput);
    }
    if (objectTypeInput) {
      next.set('objectType', objectTypeInput);
    }
    if (objectIdInput.trim()) {
      next.set('objectId', objectIdInput.trim());
    }
    if (actionInput.trim()) {
      next.set('action', actionInput.trim());
    }
    if (purchaseOrderInput.trim()) {
      next.set('purchaseOrderId', purchaseOrderInput.trim());
    }
    next.set('page', '1');
    setSearchParams(next);
  }

  function clearFilters() {
    setSearchParams(new URLSearchParams());
  }

  function changePage(nextPage: number) {
    const next = new URLSearchParams(searchParams);
    next.set('page', String(nextPage));
    setSearchParams(next);
  }

  const pageHead = (
    <div className="page-head">
      <div>
        <div className="page-eyebrow">统一时间线 · 采购 / 仓库 / 财务 / 老板 / 店铺共享同一组审计事件 · 只读</div>
        <h1 className="page-title">统一时间线</h1>
        <p className="page-subtitle">
          采购单详情内时间线与全局时间线读取同一张只追加审计事件表：以图找货及候选来源、货源确认、采购单创建、
          模拟下单、订单拉取与预付款、两批发货、两批实收、验收、上架、店铺恢复、差异创建/处理、供应商待退、
          退款到账与采购单关闭都在同一组事件中展示。每个事件包含操作人、角色、时间、对象、关键数量、金额依据与来源。
          可按角色与对象过滤；过滤只缩小显示范围，不会隐藏核心事实。
        </p>
      </div>
      <div className="page-actions">
        <Button icon={<ReloadOutlined />} onClick={() => setReloadTick((tick) => tick + 1)}>
          刷新时间线
        </Button>
      </div>
    </div>
  );

  return (
    <div className="page timeline-page">
      {pageHead}

      <section className="panel" aria-label="统一时间线筛选">
        <div className="panel-head">
          <h2 className="panel-title">
            <HistoryOutlined />
            审计事件时间线
            <span className="count-chip">{data?.total ?? '—'} 条</span>
          </h2>
          <span className="panel-hint">
            <FilterOutlined /> 角色 / 对象过滤只缩小显示范围；清除筛选可看到全部核心事实
          </span>
        </div>
        <div className="timeline-filter-bar" role="group" aria-label="时间线过滤条件">
          <label className="timeline-filter-field">
            <span className="po-field-label">角色</span>
            <Select
              aria-label="按角色过滤"
              value={roleInput}
              options={ROLE_OPTIONS}
              onChange={(value) => setRoleInput(value)}
              style={{ width: 190 }}
            />
          </label>
          <label className="timeline-filter-field">
            <span className="po-field-label">对象类型</span>
            <Select
              aria-label="按对象类型过滤"
              value={objectTypeInput}
              options={OBJECT_TYPE_OPTIONS}
              onChange={(value) => setObjectTypeInput(value)}
              style={{ width: 250 }}
            />
          </label>
          <label className="timeline-filter-field">
            <span className="po-field-label">对象 ID</span>
            <Input
              aria-label="按对象 ID 过滤"
              placeholder="如 PO-0001 / SHIP-0001 / DIFF-0001"
              value={objectIdInput}
              onChange={(event) => setObjectIdInput(event.target.value)}
              style={{ width: 250 }}
            />
          </label>
          <label className="timeline-filter-field">
            <span className="po-field-label">动作代码</span>
            <Input
              aria-label="按动作过滤"
              placeholder="如 PURCHASE_ORDER_CLOSED"
              value={actionInput}
              onChange={(event) => setActionInput(event.target.value)}
              style={{ width: 250 }}
            />
          </label>
          <label className="timeline-filter-field">
            <span className="po-field-label">采购单号</span>
            <Input
              aria-label="按采购单过滤"
              placeholder="如 PO-0001（含创建前来源事件）"
              value={purchaseOrderInput}
              onChange={(event) => setPurchaseOrderInput(event.target.value)}
              style={{ width: 250 }}
            />
          </label>
          <div className="timeline-filter-actions">
            <Button type="primary" onClick={applyFilters}>
              应用筛选
            </Button>
            <Button onClick={clearFilters}>清除筛选</Button>
          </div>
        </div>
        {data && Object.keys(data.appliedFilters).length > 0 && (
          <div className="timeline-applied-filters" aria-label="当前生效的过滤条件">
            {Object.entries(data.appliedFilters).map(([key, value]) => (
              <span className="pill pill-ghost" key={key}>
                {key} = {value}
              </span>
            ))}
            {data.purchaseOrderId && (
              <Link to={`/purchase-orders/${encodeURIComponent(data.purchaseOrderId)}`}>
                查看采购单 {data.purchaseOrderId}
              </Link>
            )}
          </div>
        )}
      </section>

      <section className="panel" aria-label="时间线事件列表">
        <div className="panel-head">
          <h2 className="panel-title">
            时间线事件
            <span className="count-chip">第 {data?.page ?? 1} / {data?.totalPages ?? 0} 页</span>
          </h2>
          <span className="panel-hint">
            {data?.notes?.join(' ')}
          </span>
        </div>
        {error && !data ? (
          <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
        ) : !data ? (
          <LoadingBlock text="正在读取统一时间线…" />
        ) : (
          <>
            {error && (
              <div className="po-action-error" role="alert">
                <strong>时间线读取失败（{error.code}）</strong>
                <span>{error.message}</span>
              </div>
            )}
            <TimelineList events={data.items} />
            {data.total > PAGE_SIZE && (
              <div className="timeline-pagination">
                <Pagination
                  current={data.page}
                  pageSize={PAGE_SIZE}
                  total={data.total}
                  showSizeChanger={false}
                  showTotal={(total, range) => `${range[0]}-${range[1]} / 共 ${total} 条`}
                  onChange={changePage}
                />
              </div>
            )}
          </>
        )}
      </section>
    </div>
  );
}

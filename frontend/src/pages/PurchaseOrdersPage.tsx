import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Button, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  FileTextOutlined,
  LockOutlined,
  PlusOutlined,
  ReloadOutlined,
  SwapOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { Page, PurchaseOrderListItem } from '../api/types';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * T5 采购单列表：展示采购单号、供应商、下单量、总金额、派生阶段与独立数量链摘要，
 * 并提供创建入口。仅采购可创建；其他角色可只读查看并看到明确的无权说明。
 */
export default function PurchaseOrdersPage() {
  const { me, operatorId } = useOperator();
  const [searchParams, setSearchParams] = useSearchParams();
  const stage = searchParams.get('stage') ?? '';
  const [data, setData] = useState<Page<PurchaseOrderListItem> | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [page, setPage] = useState(1);
  const [size, setSize] = useState(10);
  const [reloadTick, setReloadTick] = useState(0);

  useEffect(() => {
    if (!operatorId) {
      return undefined;
    }
    let cancelled = false;
    setError(null);
    apiGet<Page<PurchaseOrderListItem>>('/api/purchase-orders', operatorId, {
      page,
      size,
      stage: stage || undefined,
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
  }, [operatorId, page, size, stage, reloadTick]);

  const canCreate = me?.permissions.includes('PURCHASE_ORDER_CREATE') === true;

  const columns: ColumnsType<PurchaseOrderListItem> = [
    {
      title: '采购单号',
      key: 'purchaseOrderId',
      width: 140,
      render: (_, item) => (
        <div className="stack-cell">
          <Link className="mono po-order-link" to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}>
            {item.purchaseOrderId}
          </Link>
          <span className="mini-note">采购单</span>
        </div>
      ),
    },
    {
      title: '供应商（采购单只对应一个）',
      key: 'supplierName',
      width: 190,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="supplier-name">{item.supplierName}</span>
          <span className="mini-note mono">{item.supplierId}</span>
        </div>
      ),
    },
    {
      title: '采购行 / 内部 SKU',
      key: 'lines',
      width: 180,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.lineCount} 个采购行</span>
          <span className="mini-note mono">{item.skuCodes.join('、')}</span>
        </div>
      ),
    },
    {
      title: '下单量 / 总金额',
      key: 'total',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.totalQuantity} 个</span>
          <strong className="mono">¥{item.totalAmount}</strong>
        </div>
      ),
    },
    {
      title: '阶段',
      key: 'stage',
      width: 130,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="pill pill-amber">{item.stage.label}</span>
          <span className="mini-note">{item.stage.code}</span>
        </div>
      ),
    },
    {
      title: '独立数量链（未发生为 0）',
      key: 'quantityChain',
      width: 260,
      render: (_, item) => (
        <div className="po-list-chain">
          <span>下单量 <strong>{item.quantityChain.orderedQuantity}</strong></span>
          <span>平台已付 <strong>{item.quantityChain.platformPaidQuantity}</strong></span>
          <span>仓库实收 <strong>{item.quantityChain.warehouseReceivedQuantity}</strong></span>
          <span>上架可卖 <strong>{item.quantityChain.listedSellableQuantity}</strong></span>
        </div>
      ),
    },
    {
      title: '创建人 / 时间',
      key: 'created',
      width: 170,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.createdBy.operatorName}（{item.createdBy.roleLabel}）</span>
          <span className="mini-note">{formatDateTime(item.createdAt)}</span>
        </div>
      ),
    },
    {
      title: '操作',
      key: 'action',
      width: 96,
      render: (_, item) => (
        <Link to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}>查看详情</Link>
      ),
    },
  ];

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">采购履约工作台 · 采购单与独立数量链 · 仅采购可创建</div>
          <h1 className="page-title">采购单</h1>
          <p className="page-subtitle">
            采购单只对应一个供应商，可包含一个或多个采购行；单价、标题、供应商与来源快照在创建时冻结。
            创建采购单后阶段为“待模拟下单”；采购可在详情页执行模拟下单与订单拉取（模拟视为已支付并只生成一笔预付款）。
            创建采购单本身不会创建 1688 平台订单、预付款、库存、验收或财务记录。
          </p>
        </div>
        <div className="page-actions">
          <Button icon={<ReloadOutlined />} onClick={() => setReloadTick((tick) => tick + 1)}>
            刷新列表
          </Button>
          {canCreate ? (
            <Link className="ant-btn ant-btn-primary po-create-link" to="/purchase-orders/new">
              <PlusOutlined />
              <span>创建采购单</span>
            </Link>
          ) : (
            <Button type="primary" icon={<PlusOutlined />} disabled>
              创建采购单
            </Button>
          )}
        </div>
      </div>

      {!canCreate && me && (
        <div className="readonly-notice po-readonly-note" role="note" aria-label="只读或无权提示">
          <LockOutlined />
          <span>
            只有采购可以创建采购单；当前角色「{me.roleLabel}」{me.readOnly ? '为只读角色' : '无权创建采购单'}。
            可以只读查看采购单列表与详情。
          </span>
        </div>
      )}

      <section className="panel" aria-label="采购单列表">
        <div className="panel-head">
          <h2 className="panel-title">
            <FileTextOutlined />
            采购单列表
            <span className="count-chip">{data?.total ?? '—'} 张</span>
          </h2>
          <span className="panel-hint">
            <Link to="/sourcing">
              <SwapOutlined /> 去供应商比较页人工确认货源
            </Link>
            <span className="meta-sep">·</span>
            未人工确认的货源不能用于创建采购单，系统不会自动选源
          </span>
        </div>

        {stage && (
          <div className="timeline-applied-filters" role="status" aria-label="当前阶段筛选">
            <span className="pill pill-amber">阶段筛选：{stage}</span>
            <Button
              size="small"
              onClick={() => {
                const next = new URLSearchParams(searchParams);
                next.delete('stage');
                next.set('page', '1');
                setSearchParams(next);
                setPage(1);
              }}
            >
              清除阶段筛选
            </Button>
            <span className="mini-note">来自老板总览的阶段摘要下钻；只缩小列表范围，不改变采购单事实。</span>
          </div>
        )}

        {error && !data ? (
          <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
        ) : !data ? (
          <LoadingBlock text="正在读取采购单…" />
        ) : (
          <Table<PurchaseOrderListItem>
            rowKey="purchaseOrderId"
            columns={columns}
            dataSource={data.items}
            scroll={{ x: 1280 }}
            pagination={{
              current: data.page,
              pageSize: size,
              total: data.total,
              showSizeChanger: true,
              pageSizeOptions: ['10', '20', '50'],
              showTotal: (total, range) => `${range[0]}-${range[1]} / 共 ${total} 张`,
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
                  <div className="empty-title">暂无采购单</div>
                  <div className="empty-note">
                    采购需先在“供应商比较”页人工确认真实 1688 货源，再在采购单创建入口使用补货建议（或覆盖数量与原因）
                    创建采购单。补货建议与 AI 推荐都不会自动生成采购单。
                  </div>
                </div>
              ),
            }}
          />
        )}
      </section>

      <div className="panel po-scope-note">
        <p>
          口径说明：采购单、采购行与仓库分配是内部采购记录；货源标题、供应商、单价与来源快照来自真实 1688 列表快照并在创建时冻结；
          补货建议与采购覆盖为内部模拟数据。阶段与独立数量链由服务端从业务事实派生，客户端不能提交结果。
        </p>
        <p>
          边界：模拟下单只生成待拉取的模拟平台订单，不生成预付款；订单拉取在同一事务内把模拟平台订单视为已支付并只生成一笔预付款，
          重复拉取幂等；两者均为模拟平台动作，不代表真实交易或真实付款。未完成订单拉取的采购单不能发货或收货。
           发货、收货、验收、差异处理已分别由 T7/T8/T9/T11 交付；上架由 T10 交付；退款到账由财务确认（T12），
           全部关闭条件满足后采购单自动关闭，关闭后所有写入拒绝。
        </p>
      </div>
    </div>
  );
}

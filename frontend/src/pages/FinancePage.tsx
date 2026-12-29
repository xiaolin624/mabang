import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  AccountBookOutlined,
  LockOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { FinancePurchaseOrder, Page } from '../api/types';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * T6 财务对账（预付款只读视图）：展示订单拉取后生成的模拟预付款与平台已付数量。
 * 财务可读取预付款及金额，但不能执行模拟下单或订单拉取；本页没有任何写操作。
 * T9 起展示由验收事实派生的已验收成本（只按验收合格量 × 采购行冻结单价）、验收合格/残次/待上架数量与成本明细；
 * T11 起展示由已处理为「退款、不补发」的差异事实派生的供应商待退金额与明细（未发 SHORT、到货破损 DAMAGED）；
 * 本票不确认退款到账，也不关闭采购单（由 T12 交付），因此本页仍无任何写操作。
 */
export default function FinancePage() {
  const { me, operatorId } = useOperator();
  const [data, setData] = useState<Page<FinancePurchaseOrder> | null>(null);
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
    apiGet<Page<FinancePurchaseOrder>>('/api/finance/purchase-orders', operatorId, { page, size })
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
  }, [operatorId, page, size, reloadTick]);

  const columns: ColumnsType<FinancePurchaseOrder> = [
    {
      title: '采购单号',
      key: 'purchaseOrderId',
      width: 140,
      render: (_, item) => (
        <div className="stack-cell">
          <Link
            className="mono po-order-link"
            to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}
          >
            {item.purchaseOrderId}
          </Link>
          <span className="mini-note">采购单</span>
        </div>
      ),
    },
    {
      title: '供应商',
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
      title: '采购单总额 / 下单量',
      key: 'total',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <strong className="mono">¥{item.totalAmount}</strong>
          <span className="mini-note">{item.totalQuantity} 个 · {item.currency}</span>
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
          <span className="mini-note mono">{item.stage.code}</span>
          <span className="mini-note">{item.closed ? '采购单已关闭' : '采购单未关闭'}</span>
        </div>
      ),
    },
    {
      title: '模拟平台订单',
      key: 'platformOrder',
      width: 200,
      render: (_, item) =>
        item.platformOrder ? (
          <div className="stack-cell">
            <span className="mono">{item.platformOrder.platformOrderNo}</span>
            <span className="mini-note">
              {item.platformOrder.statusLabel} · 模拟下单 {formatDateTime(item.platformOrder.placedAt)}
            </span>
            {item.platformOrder.pulledAt && (
              <span className="mini-note">
                订单拉取 {formatDateTime(item.platformOrder.pulledAt)}
              </span>
            )}
            <DataSourceTag
              kind={item.platformOrder.dataSource}
              label={item.platformOrder.dataSourceLabel}
            />
          </div>
        ) : (
          <span className="mini-note">尚未模拟下单</span>
        ),
    },
    {
      title: '平台已付量（模拟）',
      key: 'platformPaidQuantity',
      width: 140,
      render: (_, item) => (
        <div className="stack-cell">
          <strong>{item.platformPaidQuantity} / {item.totalQuantity} 个</strong>
          <span className="mini-note">未拉取订单不视为已支付</span>
        </div>
      ),
    },
    {
      title: '预付款（模拟）',
      key: 'prepayment',
      width: 230,
      render: (_, item) =>
        item.prepayment ? (
          <div className="stack-cell">
            <strong className="mono po-price">¥{item.prepayment.amount}</strong>
            <span className="mini-note">
              预付款编号 {item.prepayment.prepaymentId} · 已付 {item.prepayment.paidQuantity} 个
            </span>
            <span className="mini-note">
              {formatDateTime(item.prepayment.recordedAt)} · {item.prepayment.recordedBy.operatorName}（
              {item.prepayment.recordedBy.roleLabel}）
            </span>
            <span className="pill pill-ok">已记录（模拟）</span>
          </div>
        ) : (
          <div className="stack-cell">
            <span className="pill pill-ghost">尚未生成</span>
            <span className="mini-note">需由采购完成订单拉取后才会生成一笔预付款</span>
          </div>
        ),
    },
    {
      title: '预付款状态',
      key: 'prepaymentStatus',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span>{item.prepaymentStatusLabel}</span>
          <span className="mini-note mono">{item.prepaymentStatus}</span>
          {item.prepayment && (
            <DataSourceTag kind={item.prepayment.dataSource} label={item.prepayment.dataSourceLabel} />
          )}
        </div>
      ),
    },
    {
      title: '已验收成本（合格量 × 冻结单价）',
      key: 'acceptedCost',
      width: 230,
      render: (_, item) => (
        <div className="stack-cell">
          <strong className="mono po-price">¥{item.acceptedCost}</strong>
          <span className="mini-note">已实收未验收 {item.receivedNotAcceptedQuantity} 个</span>
          <span className="mini-note">验收合格 {item.acceptedQualifiedQuantity} 个</span>
          <span className="mini-note">
            待上架 {item.pendingListingQuantity} 个 · 残次 {item.defectiveQuantity} 个 · 上架可卖 {item.listedSellableQuantity} 个
          </span>
          {item.acceptedCostLines?.map((line) => (
            <span className="mini-note" key={line.lineId}>
              行 #{line.lineNo} 成本：{line.formula}
            </span>
          ))}
        </div>
      ),
    },
    {
      title: '供应商待退（退款、不补发）',
      key: 'supplierPendingRefund',
      width: 300,
      render: (_, item) => (
        <div className="stack-cell">
          <strong className="mono po-price" aria-label={`供应商待退 ${item.supplierPendingRefund}`}>
            ¥{item.supplierPendingRefund}
          </strong>
          <span className="mini-note">
            待退 {item.supplierPendingRefundQuantity} 个 · 仅来自已处理为退款、不补发的差异
          </span>
          {item.supplierRefundLines.length === 0 ? (
            <span className="mini-note">尚无已处理差异形成的供应商待退</span>
          ) : (
            item.supplierRefundLines.map((line) => (
              <span className="mini-note" key={line.discrepancyId}>
                {line.typeLabel} {line.quantity} 个：{line.formula}（{line.discrepancyId}，
                {line.processedBy?.operatorName ?? '—'} · {formatDateTime(line.processedAt)}）
              </span>
            ))
          )}
          <span className="mini-note">
            尚未确认退款到账（T12 交付）；采购单仍未关闭，本页无确认到账动作。
          </span>
        </div>
      ),
    },
    {
      title: '操作',
      key: 'action',
      width: 110,
      render: (_, item) => (
        <Link to={`/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}`}>查看采购单</Link>
      ),
    },
  ];

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <div className="page-eyebrow">财务对账 · 预付款只读视图 · 模拟平台动作 · 已验收成本 · 上架可卖 · 供应商待退</div>
          <h1 className="page-title">财务对账</h1>
          <p className="page-subtitle">
            财务可只读查看订单拉取后生成的模拟预付款与平台已付数量。模拟下单与订单拉取仅采购可执行，
            财务不能执行模拟下单或订单拉取。已验收成本只按验收合格数量 × 采购行冻结单价确认，
            残次品、未验收与未发数量不计入成本；预付款仍为整单已付，不因验收变化。上架可卖与待上架由仓库上架事实派生，
            上架不改变已验收成本或预付款。供应商待退只来自已处理为「退款、不补发」的未发与到货破损差异，
            财务可只读查看金额与明细；本票不确认退款到账。
          </p>
        </div>
        <div className="page-actions">
          <Button icon={<ReloadOutlined />} onClick={() => setReloadTick((tick) => tick + 1)}>
            刷新列表
          </Button>
        </div>
      </div>

      {me && (
        <div className="readonly-notice po-readonly-note" role="note" aria-label="财务视图只读提示">
          <LockOutlined />
          <span>
            当前角色「{me.roleLabel}」只读查看财务预付款视图；模拟下单与订单拉取仅采购可执行
            {me.role === 'FINANCE' ? '，财务不能执行模拟下单或订单拉取' : ''}。
            T9 起展示已验收成本、验收合格/残次/待上架与未验收数量；
            T11 起展示供应商待退金额及未发/到货破损明细；退款到账确认与采购单关闭由 T12 交付，本页无确认到账动作。
          </span>
        </div>
      )}

      <section className="panel" aria-label="预付款列表">
        <div className="panel-head">
          <h2 className="panel-title">
            <AccountBookOutlined />
            预付款列表
            <span className="count-chip">{data?.total ?? '—'} 张采购单</span>
            <DataSourceTag kind="SIMULATED_PLATFORM_ACTION" label="模拟平台动作" />
          </h2>
          <span className="panel-hint">
            预付款在订单拉取时生成且只生成一笔，金额等于采购单/模拟平台订单整单总额；重复拉取幂等
          </span>
        </div>

        {error && !data ? (
          <ErrorBlock error={error} onRetry={() => setReloadTick((tick) => tick + 1)} />
        ) : !data ? (
          <LoadingBlock text="正在读取财务预付款视图…" />
        ) : (
          <Table<FinancePurchaseOrder>
            rowKey="purchaseOrderId"
            columns={columns}
            dataSource={data.items}
            scroll={{ x: 1640 }}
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
                  <div className="empty-title">暂无预付款记录</div>
                  <div className="empty-note">
                    采购需先在采购单详情执行“模拟下单”和“订单拉取”，模拟平台订单视为已支付后才会生成一笔预付款；
                    财务视图随后可看到预付款金额与平台已付数量。
                  </div>
                </div>
              ),
            }}
          />
        )}
      </section>

      <div className="panel po-scope-note">
        <p>
          口径说明：预付款仅在订单拉取时生成一笔，金额等于采购单/模拟平台订单整单总额，平台已付数量等于整单数量；
          未拉取订单不视为已支付，不生成预付款，平台已付量为 0。
        </p>
        <p>
          边界：预付款是系统内的模拟平台动作记录，不代表真实交易或真实付款；本页展示预付款、平台已付量、
          已验收成本（只按验收合格量 × 采购行冻结单价，残次/未验收/未发不计入）、验收合格、待上架、残次与未验收数量；
          供应商待退只来自已处理为「退款、不补发」的差异（未发 SHORT、到货破损 DAMAGED），金额 = 差异数量 ×
          采购行冻结单价，由服务端计算；确认退款到账与采购单关闭由 T12 交付，本页不生成到账或已退款记录。
        </p>
        <p>
          角色：五个角色均可只读查看本页；模拟下单与订单拉取只能由采购执行，财务不能执行模拟下单或订单拉取。
        </p>
      </div>
    </div>
  );
}

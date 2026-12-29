import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  AccountBookOutlined,
  LockOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { apiGet, apiPost, asApiError, type ApiRequestError } from '../api/client';
import type {
  FinancePurchaseOrder,
  Page,
  RefundArrivalActionResult,
} from '../api/types';
import { DataSourceTag } from '../components/DataSourceTag';
import { ErrorBlock, LoadingBlock } from '../components/PageStates';
import { useOperator } from '../context/OperatorContext';
import { formatDateTime } from '../utils/format';

/**
 * T6 财务对账视图：展示订单拉取后生成的模拟预付款与平台已付数量。
 * T9 起展示由验收事实派生的已验收成本、验收合格/残次/待上架数量与成本明细；
 * T11 起展示由已处理为「退款、不补发」的差异事实派生的供应商待退金额与明细（未发 SHORT、到货破损 DAMAGED）；
 * T12 起财务可在此确认退款到账（仅 FINANCE 可写，其他角色 403），显示待退/到账状态与幂等提示，
 * 并展示采购单关闭条件与关闭状态。确认本身只结清待退，其他关闭条件不满足时采购单保持打开。
 */
export default function FinancePage() {
  const { me, operatorId } = useOperator();
  const [data, setData] = useState<Page<FinancePurchaseOrder> | null>(null);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [page, setPage] = useState(1);
  const [size, setSize] = useState(10);
  const [reloadTick, setReloadTick] = useState(0);
  const [actionBusy, setActionBusy] = useState<string | null>(null);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const [actionError, setActionError] = useState<ApiRequestError | null>(null);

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

  async function confirmRefundArrival(item: FinancePurchaseOrder) {
    if (!operatorId || actionBusy) {
      return;
    }
    setActionBusy(item.purchaseOrderId);
    setActionError(null);
    setActionMessage(null);
    try {
      const result = await apiPost<RefundArrivalActionResult>(
        `/api/finance/purchase-orders/${encodeURIComponent(item.purchaseOrderId)}/refund-arrival`,
        operatorId,
        {},
      );
      setData((current) => (current
        ? {
          ...current,
          items: current.items.map((existing) => (
            existing.purchaseOrderId === item.purchaseOrderId ? result.finance : existing
          )),
        }
        : current));
      setActionMessage(
        result.idempotent
          ? `幂等确认：${result.message}`
          : result.message,
      );
    } catch (requestError: unknown) {
      setActionError(asApiError(requestError));
    } finally {
      setActionBusy(null);
    }
  }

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
      title: '阶段 / 关闭状态',
      key: 'stage',
      width: 150,
      render: (_, item) => (
        <div className="stack-cell">
          <span className="pill pill-amber">{item.stage.label}</span>
          <span className="mini-note mono">{item.stage.code}</span>
          <span className="mini-note">
            {item.closed ? '采购单已关闭' : '采购单未关闭'}
          </span>
          {item.closed && item.closedAt && (
            <span className="mini-note">
              关闭时间 {formatDateTime(item.closedAt)}
              {item.closedBy ? ` · ${item.closedBy.operatorName}（${item.closedBy.roleLabel}）` : ''}
            </span>
          )}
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
      width: 320,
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
          <span className="mini-note" aria-label="供应商待退口径说明">
            {item.supplierPendingRefundNote}
          </span>
        </div>
      ),
    },
    {
      title: '退款到账',
      key: 'refundArrival',
      width: 330,
      render: (_, item) => {
        const isFinance = me?.role === 'FINANCE';
        const reasons = [
          ...(isFinance ? [] : [`仅财务可确认退款到账；当前角色「${me?.roleLabel ?? '—'}」无权操作。`]),
          ...(item.refundConfirmationBlockedReasons ?? []),
        ];
        const disabled = !isFinance || !item.canConfirmRefundArrival || actionBusy !== null;
        return (
          <div className="stack-cell" aria-label={`退款到账 ${item.purchaseOrderId}`}>
            <span className={item.refundStatus === 'ARRIVED' ? 'pill pill-ok' : 'pill pill-amber'}>
              {item.refundStatusLabel}
            </span>
            <span className="mini-note mono">{item.refundStatus}</span>
            <span className="mini-note">
              已到账 <strong>¥{item.refundArrivedAmount}</strong>（{item.refundArrivedQuantity} 个）· 待退余额{' '}
              <strong>¥{item.supplierRefundOutstandingAmount}</strong>
            </span>
            {item.refundArrival ? (
              <>
                <span className="mini-note">
                  到账记录 <span className="mono">{item.refundArrival.refundArrivalId}</span> · ¥
                  {item.refundArrival.amount}（{item.refundArrival.refundQuantity} 个）·{' '}
                  {item.refundArrival.statusLabel}
                </span>
                <span className="mini-note">
                  {formatDateTime(item.refundArrival.recordedAt)} · {item.refundArrival.recordedBy.operatorName}（
                  {item.refundArrival.recordedBy.roleLabel}）
                </span>
                <DataSourceTag
                  kind={item.refundArrival.dataSource}
                  label={item.refundArrival.dataSourceLabel}
                />
              </>
            ) : (
              <span className="mini-note">尚无退款到账记录</span>
            )}
            <Button
              size="small"
              type="primary"
              disabled={disabled}
              loading={actionBusy === item.purchaseOrderId}
              aria-label={`确认退款到账 ${item.purchaseOrderId}`}
              onClick={() => void confirmRefundArrival(item)}
            >
              确认退款到账
            </Button>
            {reasons.length > 0 && (
              <span className="mini-note" role="note" aria-label={`确认退款到账禁用原因 ${item.purchaseOrderId}`}>
                {reasons.join(' ')}
              </span>
            )}
            {item.closed && (
              <span className="mini-note">采购单已关闭：终态，不能再确认退款到账或执行其他写入。</span>
            )}
          </div>
        );
      },
    },
    {
      title: '关闭条件',
      key: 'closeReadiness',
      width: 320,
      render: (_, item) => (
        <div className="stack-cell" aria-label={`关闭条件 ${item.purchaseOrderId}`}>
          <span className={item.closeReadiness.allSatisfied ? 'pill pill-ok' : 'pill pill-ghost'}>
            {item.closeReadiness.allSatisfied ? '全部关闭条件已满足' : '关闭条件未全部满足'}
          </span>
          {(item.closeReadiness.conditions ?? []).map((condition) => (
            <span className="mini-note" key={condition.code}>
              {condition.satisfied ? '✓' : '✗'} {condition.label}：{condition.detail}
            </span>
          ))}
          {item.closeReadiness.blockingReasons.length > 0 && (
            <span className="mini-note" role="note" aria-label={`关闭阻塞原因 ${item.purchaseOrderId}`}>
              保持打开：{item.closeReadiness.blockingReasons.join('；')}
            </span>
          )}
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
          <div className="page-eyebrow">财务对账 · 预付款 · 已验收成本 · 上架可卖 · 供应商待退 · 退款到账 · 采购单关闭</div>
          <h1 className="page-title">财务对账</h1>
          <p className="page-subtitle">
            财务可查看订单拉取后生成的模拟预付款与平台已付数量、只按验收合格数量 × 采购行冻结单价确认的已验收成本、
            供应商待退与退款到账。供应商待退只来自已处理为「退款、不补发」的未发与到货破损差异；
            存在待处理差异时不能确认退款到账。财务确认一次退款到账即结清本单当前全部待退，重复确认幂等且不新增记录；
            确认本身不等于无条件关闭采购单：只有可收余量为 0、未发全部取消、实收全部验收、合格全部上架、
            无待处理差异且供应商待退全部到账时才自动关闭。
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
            当前角色「{me.roleLabel}」只读查看财务预付款视图；模拟下单与订单拉取仅采购可执行，
            财务不能执行模拟下单或订单拉取。
            {me.role === 'FINANCE'
              ? '财务可在本页确认退款到账（仅结清待退；全部关闭条件满足后采购单自动关闭）。'
              : '只有财务可以确认退款到账，其他角色确认返回 403。'}
            验收/上架仅仓库可执行，差异处理仅采购可执行。
            退款到账为模拟财务记录，不代表真实银行流水；采购单关闭为终态，关闭后所有写入拒绝。
          </span>
        </div>
      )}

      {actionMessage && (
        <div className="po-success" role="status" aria-label="退款到账结果">
          {actionMessage}
        </div>
      )}
      {actionError && (
        <div className="po-action-error" role="alert" aria-label="退款到账错误">
          <strong>
            {actionError.status === 403
              ? '退款到账因角色无权被拒绝'
              : actionError.status === 409
                ? '退款到账因业务状态被拒绝'
                : actionError.status === 422
                  ? '退款到账因输入字段被拒绝'
                  : '退款到账被拒绝'}
            （{actionError.code} · HTTP {actionError.status}）
          </strong>
          <span>{actionError.message}</span>
        </div>
      )}

      <section className="panel" aria-label="预付款列表">
        <div className="panel-head">
          <h2 className="panel-title">
            <AccountBookOutlined />
            预付款与退款对账列表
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
          <LoadingBlock text="正在读取财务预付款与退款对账视图…" />
        ) : (
          <Table<FinancePurchaseOrder>
            rowKey="purchaseOrderId"
            columns={columns}
            dataSource={data.items}
            scroll={{ x: 2500 }}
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
                    财务视图随后可看到预付款金额与平台已付数量、供应商待退与退款到账。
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
          退款到账：只结清本单供应商待退，不改变已验收成本、预付款或库存；确认前必须没有任何待处理（PENDING）差异；
          每次确认按已处理差异形成的未到账待退金额一次性入账，重复确认幂等且不新增到账记录与审计。
          退款到账是财务确认的模拟记录，不代表真实银行流水。
        </p>
        <p>
          采购单关闭：必须同时满足所有采购行可收余量为 0、未发余量全部取消、全部仓库实收完成验收、
          全部验收合格量完成上架、无待处理差异、供应商待退全部退款到账；满足后由最后一个动作自动关闭，
          关闭为终态，关闭后所有写入均返回 409。
        </p>
        <p>
          角色：五个角色均可只读查看本页；模拟下单与订单拉取只能由采购执行，验收与上架只能由仓库执行，
          差异处理只能由采购执行，确认退款到账只能由财务执行（其他角色 403）。
        </p>
      </div>
    </div>
  );
}

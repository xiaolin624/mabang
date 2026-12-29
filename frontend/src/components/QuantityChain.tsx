import type { PurchaseOrderQuantityChain } from '../api/types';
import { DataSourceTag } from './DataSourceTag';

const CHAIN_FIELDS: { key: keyof PurchaseOrderQuantityChain; label: string }[] = [
  { key: 'orderedQuantity', label: '下单量' },
  { key: 'platformPaidQuantity', label: '平台已付量' },
  { key: 'supplierDeclaredShippedQuantity', label: '供应商声明发货量' },
  { key: 'inTransitQuantity', label: '在途' },
  { key: 'unshippedQuantity', label: '未发余量' },
  { key: 'warehouseReceivedQuantity', label: '仓库实收' },
  { key: 'receivedNotAcceptedQuantity', label: '未验收' },
  { key: 'acceptedQualifiedQuantity', label: '验收合格' },
  { key: 'pendingListingQuantity', label: '待上架' },
  { key: 'listedSellableQuantity', label: '上架可卖' },
  { key: 'defectiveQuantity', label: '残次' },
  { key: 'cancelledUnshippedQuantity', label: '已取消未发' },
  { key: 'settledQuantity', label: '已结算' },
];

/**
 * 独立数量口径面板：同时展示下单量、平台已付、供应商声明发货、在途、仓库实收、验收合格、待上架、
 * 上架可卖、残次、已取消未发与已结算；每个值由服务端计算，未发生为 0，互不覆盖。
 */
export function QuantityChainPanel({
  chain,
  title,
  className,
}: {
  chain: PurchaseOrderQuantityChain;
  title: string;
  className?: string;
}) {
  return (
    <section className={`po-chain ${className ?? ''}`} aria-label={title}>
      <div className="po-chain-head">
        <h3 className="po-panel-title">{title}</h3>
        <DataSourceTag kind={chain.dataSource} label={chain.dataSourceLabel} />
        <span className="mini-note">每个口径独立计算、互不覆盖；未发生为 0。</span>
      </div>
      <div className="po-chain-grid" role="list">
        {CHAIN_FIELDS.map((field) => {
          const value = chain[field.key] as number;
          return (
            <div
              role="listitem"
              key={field.key}
              className={`po-chain-item ${field.key === 'orderedQuantity' ? 'po-chain-primary' : ''}`}
              aria-label={`${field.label} ${value}`}
            >
              <span className="po-chain-label">{field.label}</span>
              <span className="po-chain-value-line">
                <strong className="po-chain-value">{value}</strong>
                <span className="po-chain-unit">个</span>
              </span>
            </div>
          );
        })}
      </div>
      <p className="po-chain-note">{chain.note}</p>
    </section>
  );
}

import { Link } from 'react-router-dom';
import type { TimelineEvent } from '../api/types';
import { DataSourceTag } from './DataSourceTag';
import { formatDateTime } from '../utils/format';

/**
 * T13 统一时间线列表：采购单详情与全局时间线共用同一个组件与同一个服务端事件模型。
 * 每个事件都展示操作人、角色、时间、对象、关键数量、金额依据与来源；明细可展开查看原始审计细节。
 */
export function TimelineList({ events }: { events: TimelineEvent[] }) {
  if (events.length === 0) {
    return (
      <div className="empty-state">
        <div className="empty-title">暂无时间线事件</div>
        <div className="empty-note">
          当前筛选下没有审计事件；清除筛选可查看全部核心事实。审计事件只追加、不修改。
        </div>
      </div>
    );
  }

  return (
    <ol className="timeline-list" aria-label="统一时间线事件">
      {events.map((event) => (
        <li
          key={event.id}
          id={`timeline-event-${event.id}`}
          className="timeline-item"
          data-action={event.action}
          aria-label={`时间线事件 ${event.actionLabel} ${event.action}`}
        >
          <div className="timeline-head">
            <time className="timeline-time" dateTime={event.occurredAt}>
              {formatDateTime(event.occurredAt)}
            </time>
            <span className="timeline-operator">
              {event.operator.name}
              <span className="mini-note">（{event.operator.roleLabel} · {event.operator.role}）</span>
            </span>
            <span className="pill pill-ghost timeline-category">{event.categoryLabel}</span>
            <DataSourceTag kind={event.source} label={event.sourceLabel} />
            {event.simulated && <span className="pill pill-amber">{event.simulationLabel ?? '模拟'}</span>}
            <span className="mini-note mono timeline-action-code">{event.action}</span>
          </div>

          <div className="timeline-title-row">
            <strong className="timeline-action">{event.actionLabel}</strong>
          </div>

          <div className="timeline-object-row">
            <span className="mini-note">对象</span>
            <span>
              {event.objectLabel} <code className="hash">{event.objectId}</code>
            </span>
            {event.purchaseOrderId && (
              <Link to={`/purchase-orders/${encodeURIComponent(event.purchaseOrderId)}`}>
                采购单 {event.purchaseOrderId}
              </Link>
            )}
            {event.skuCode && (
              <Link to={`/catalog/skus/${encodeURIComponent(event.skuCode)}`}>{event.skuCode}</Link>
            )}
            {event.drillPath && (
              <Link to={event.drillPath} className="timeline-drill">
                查看对象详情
              </Link>
            )}
          </div>

          {event.quantities.length > 0 && (
            <div className="timeline-quantities" role="list" aria-label="关键数量">
              {event.quantities.map((quantity, index) => (
                <span
                  role="listitem"
                  key={`${quantity.label}-${index}`}
                  className="timeline-quantity"
                  aria-label={`${quantity.label} ${quantity.value} ${quantity.unit}`}
                >
                  <span className="mini-note">{quantity.label}</span>
                  <strong>{quantity.value}</strong>
                  <span className="timeline-unit">{quantity.unit}</span>
                </span>
              ))}
            </div>
          )}

          {event.amount && (
            <div className="timeline-amount">
              <span className="mini-note">{event.amountLabel}</span>
              <strong className="mono timeline-amount-value">¥{event.amount}</strong>
              {event.amountBasis && (
                <span className="mini-note timeline-amount-basis">金额依据：{event.amountBasis}</span>
              )}
            </div>
          )}

          {event.sources.length > 0 && (
            <ul className="timeline-sources" aria-label="来源与依据">
              {event.sources.map((source, index) => (
                <li key={`${source.label}-${index}`}>
                  <span className="mini-note">{source.label}：</span>
                  {source.url ? (
                    <a href={source.url} target="_blank" rel="noopener noreferrer">{source.value}</a>
                  ) : (
                    <span>{source.value}</span>
                  )}
                </li>
              ))}
            </ul>
          )}

          <p className="timeline-summary">{event.summary}</p>

          <details className="timeline-raw">
            <summary>展开审计明细（操作人、角色、时间、对象、数量、金额依据与来源）</summary>
            <pre>{JSON.stringify(event.details, null, 2)}</pre>
          </details>
        </li>
      ))}
    </ol>
  );
}

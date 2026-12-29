import { DataSourceTag } from './DataSourceTag';
import type { DataSourceLegendItem } from '../api/types';

/** 数据口径说明：五类数据来源在整套界面中的含义。 */
export function DataSourceLegend({ items }: { items: DataSourceLegendItem[] }) {
  return (
    <div className="legend-list">
      {(items.length > 0 ? items : [
        { key: 'REAL_1688_SNAPSHOT', label: '真实 1688 快照', description: '来自 1688 公开页面的真实货源快照。' },
        { key: 'INTERNAL_CATALOG', label: '内部目录主数据', description: '本系统维护的内部 SKU 与分类。' },
        { key: 'INTERNAL_SIMULATION', label: '内部模拟数据', description: '演示用模拟销量、库存等。' },
        { key: 'SIMULATED_PLATFORM_ACTION', label: '模拟平台动作', description: '系统内模拟下单、支付与发货。' },
        { key: 'AI_SUGGESTION', label: 'AI 建议', description: 'AI 仅提供候选与建议。' },
      ]).map((item) => (
        <div className="legend-item" key={item.key}>
          <DataSourceTag kind={item.key} label={item.label} />
          <p>{item.description}</p>
        </div>
      ))}
    </div>
  );
}

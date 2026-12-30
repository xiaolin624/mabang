const STYLES: Record<string, { className: string; label: string }> = {
  REAL_1688_SNAPSHOT: { className: 'real', label: '真实 1688 快照' },
  INTERNAL_CATALOG: { className: 'internal', label: '内部目录主数据' },
  INTERNAL_SIMULATION: { className: 'sim', label: '内部模拟数据' },
  SIMULATED_PLATFORM_ACTION: { className: 'sim-action', label: '模拟平台动作' },
  AI_SUGGESTION: { className: 'ai', label: 'AI 建议' },
  PURCHASER_DECISION: { className: 'internal', label: '采购人工确认' },
  SERVER_DERIVED: { className: 'internal', label: '服务端派生' },
};

/** 数据来源标签：真实快照、内部主数据、内部模拟、模拟平台动作与 AI 建议有稳定的视觉区分。 */
export function DataSourceTag({ kind, label }: { kind: string; label?: string }) {
  const style = STYLES[kind] ?? { className: 'internal', label: kind };
  return (
    <span className={`ds-tag ${style.className}`} data-source-kind={kind} title={label ?? style.label}>
      {label ?? style.label}
    </span>
  );
}

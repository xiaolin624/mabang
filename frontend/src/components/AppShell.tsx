import { NavLink, Outlet } from 'react-router-dom';
import {
  AccountBookOutlined,
  AppstoreOutlined,
  AuditOutlined,
  CameraOutlined,
  CalculatorOutlined,
  DashboardOutlined,
  FileTextOutlined,
  FieldTimeOutlined,
  HistoryOutlined,
  InboxOutlined,
  LockOutlined,
  ShopOutlined,
  SwapOutlined,
} from '@ant-design/icons';
import { Button, Spin } from 'antd';
import { useOperator } from '../context/OperatorContext';

/**
 * 运营指挥台外壳：顶部固定演示视角与当前操作人、左侧主导航、右侧任务区。
 * 角色与只读标记来自服务端 /api/me 的推导结果。
 */
export function AppShell() {
  const { operators, me, switchingTo, switchTo, bootError } = useOperator();

  if (bootError) {
    return (
      <div className="boot-splash" role="alert">
        <div className="boot-card">
          <div className="page-eyebrow">本地演示启动失败</div>
          <h1 className="page-title">无法读取演示身份</h1>
          <p className="page-subtitle">{bootError.message}{bootError.code ? `（${bootError.code}）` : ''}</p>
          <Button type="primary" onClick={() => window.location.reload()}>
            刷新页面重试
          </Button>
        </div>
      </div>
    );
  }

  if (!me) {
    return (
      <div className="boot-splash" role="status" aria-live="polite">
        <div className="boot-card">
          <Spin size="large" />
          <div className="boot-text">正在读取演示身份…</div>
        </div>
      </div>
    );
  }

  const activeOperatorId = me.operator.id;

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <div className="brand-mark" aria-hidden="true">马</div>
          <div className="brand-copy">
            <div className="brand-name">
              马帮 <span className="brand-divider">/</span> 采供协同工作台
            </div>
            <div className="brand-sub">跨境采购 · 仓储 · 结算</div>
          </div>
        </div>

        <div className="topbar-right">
          <div className="role-switch-wrap">
            <span className="view-label">演示视角</span>
            <div className="role-switcher" role="group" aria-label="切换演示视角">
              {operators.map((operator) => (
                <button
                  key={operator.id}
                  type="button"
                  aria-pressed={activeOperatorId === operator.id}
                  aria-label={`切换到${operator.roleLabel}视角`}
                  title={`${operator.name} · ${operator.roleLabel}${operator.readOnly ? '（只读）' : ''}`}
                  disabled={switchingTo !== null}
                  onClick={() => {
                    void switchTo(operator.id);
                  }}
                >
                  {operator.roleLabel}
                </button>
              ))}
            </div>
          </div>

          <div
            className="identity-chip"
            role="status"
            aria-label={`当前演示身份 ${me.operator.name} · ${me.roleLabel}${me.readOnly ? '（只读）' : ''}；角色由服务端根据演示操作人标识推导，客户端不能声明角色`}
            title="角色由服务端根据演示操作人标识推导，客户端不能声明角色"
          >
            <div className="identity-avatar" aria-hidden="true">{me.operator.name.slice(0, 1)}</div>
            <div className="identity-copy">
              <div className="identity-name">
                {me.operator.name}
                {me.readOnly && (
                  <span className="readonly-tag">
                    <LockOutlined /> 只读
                  </span>
                )}
              </div>
              <div className="identity-meta">
                <span className="role-text">{me.roleLabel}</span>
                <span className="meta-sep">·</span>
                <span className="job-title">{me.operator.jobTitle}</span>
              </div>
            </div>
          </div>
        </div>
      </header>

      <div className="shell-body">
        <nav className="sidenav" aria-label="主导航">
          <div className="nav-section-label">决策总览</div>
          <NavLink
            to="/overview"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <DashboardOutlined />
            <span>老板总览</span>
          </NavLink>
          <NavLink
            to="/timeline"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <FieldTimeOutlined />
            <span>统一时间线</span>
          </NavLink>
          <div className="nav-section-label">采供工作台</div>
          <NavLink
            to="/catalog"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <AppstoreOutlined />
            <span>商品与货源</span>
          </NavLink>
          <NavLink
            to="/sources"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <HistoryOutlined />
            <span>来源与导入</span>
          </NavLink>
          <NavLink
            to="/ai-search"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <CameraOutlined />
            <span>AI 以图找货</span>
          </NavLink>
          <NavLink
            to="/sourcing"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <SwapOutlined />
            <span>供应商比较</span>
          </NavLink>
          <NavLink
            to="/replenishment"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <CalculatorOutlined />
            <span>补货建议</span>
          </NavLink>
          <NavLink
            to="/purchase-orders"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <FileTextOutlined />
            <span>采购单</span>
          </NavLink>
          <div className="nav-section-label">履约与结算</div>
          <NavLink
            to="/warehouse"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <InboxOutlined />
            <span>仓库作业</span>
          </NavLink>
          <NavLink
            to="/finance"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <AccountBookOutlined />
            <span>财务对账</span>
          </NavLink>
          <NavLink
            to="/store"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <ShopOutlined />
            <span>店铺库存</span>
          </NavLink>
          <NavLink
            to="/audit"
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <AuditOutlined />
            <span>审计事件</span>
          </NavLink>

          <div className="nav-footer">
            <strong>本地真实快照 + 内部模拟</strong>
            <span>快照版本与导入记录见「来源与导入」</span>
            <span>不访问 1688 · 数据来源明确标识</span>
          </div>
        </nav>

        <main className="main">
          <div className="content">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  );
}

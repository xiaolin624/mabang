import type { ThemeConfig } from 'antd';

export const themeConfig: ThemeConfig = {
  token: {
    colorPrimary: '#1c5d52',
    colorInfo: '#1c5d52',
    colorSuccess: '#0f6b4f',
    colorWarning: '#b54708',
    colorError: '#b42318',
    colorText: '#1b2230',
    colorTextSecondary: '#5a6270',
    colorBorder: '#e3ded2',
    colorBorderSecondary: '#ece7dc',
    colorBgLayout: '#f2efe8',
    colorBgContainer: '#ffffff',
    borderRadius: 8,
    borderRadiusLG: 12,
    controlHeight: 36,
    fontFamily:
      '"PingFang SC", "HarmonyOS Sans SC", "Microsoft YaHei", "Noto Sans SC", system-ui, -apple-system, "Segoe UI", sans-serif',
    fontSize: 14,
  },
  components: {
    Table: {
      headerBg: '#faf8f3',
      headerColor: '#5a6270',
      rowHoverBg: '#fbf9f4',
      borderColor: '#ece7dc',
      cellPaddingBlock: 12,
      cellPaddingInline: 12,
      headerSplitColor: 'transparent',
    },
    Select: {
      optionSelectedBg: '#e3f0ec',
    },
    Button: {
      primaryShadow: 'none',
    },
    Pagination: {
      itemActiveBg: '#1c5d52',
    },
  },
};

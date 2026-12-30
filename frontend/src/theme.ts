import type { ThemeConfig } from 'antd';

export const themeConfig: ThemeConfig = {
  token: {
    colorPrimary: '#0071ec',
    colorInfo: '#0071ec',
    colorSuccess: '#1f7a3a',
    colorWarning: '#b25000',
    colorError: '#b42318',
    colorLink: '#0062ce',
    colorText: '#1d1d1f',
    colorTextSecondary: '#5f5f66',
    colorBorder: '#d2d2d7',
    colorBorderSecondary: '#e5e5ea',
    colorBgLayout: '#f5f5f7',
    colorBgContainer: '#ffffff',
    colorBgElevated: '#ffffff',
    borderRadius: 10,
    borderRadiusLG: 18,
    borderRadiusSM: 8,
    controlHeight: 38,
    boxShadow: '0 14px 40px rgba(0, 0, 0, 0.10)',
    boxShadowSecondary: '0 10px 30px rgba(0, 0, 0, 0.10)',
    fontFamily:
      '-apple-system, BlinkMacSystemFont, "SF Pro Text", "SF Pro Display", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "Helvetica Neue", Arial, sans-serif',
    fontSize: 14,
  },
  components: {
    Table: {
      headerBg: 'transparent',
      headerColor: '#5f5f66',
      rowHoverBg: '#f5f5f7',
      borderColor: '#e5e5ea',
      cellPaddingBlock: 14,
      cellPaddingInline: 14,
      headerSplitColor: 'transparent',
    },
    Select: {
      optionSelectedBg: '#e8f1fd',
      borderRadius: 10,
      controlHeight: 38,
    },
    Input: {
      borderRadius: 10,
      controlHeight: 38,
      activeShadow: '0 0 0 3px rgba(0, 122, 255, 0.26)',
    },
    Button: {
      primaryShadow: 'none',
      defaultShadow: 'none',
      borderRadius: 10,
      controlHeight: 38,
      fontWeight: 500,
    },
    Pagination: {
      itemActiveBg: '#0062ce',
    },
    Modal: {
      borderRadiusLG: 20,
      contentBg: '#ffffff',
      headerBg: '#ffffff',
    },
    Card: {
      borderRadiusLG: 18,
    },
  },
};

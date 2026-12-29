import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { apiGet, asApiError, type ApiRequestError } from '../api/client';
import type { MeResponse, Operator, OperatorListResponse } from '../api/types';

const STORAGE_KEY = 'mabang.demoOperatorId';

interface OperatorContextValue {
  operators: Operator[];
  me: MeResponse | null;
  operatorId: string | null;
  switchingTo: string | null;
  bootError: ApiRequestError | null;
  switchTo: (operatorId: string) => Promise<void>;
}

const OperatorContext = createContext<OperatorContextValue | null>(null);

/**
 * 演示身份上下文：只保存操作人标识（localStorage），角色始终来自服务端 /api/me 的推导结果。
 */
export function OperatorProvider({ children }: { children: ReactNode }) {
  const [operators, setOperators] = useState<Operator[]>([]);
  const [me, setMe] = useState<MeResponse | null>(null);
  const [switchingTo, setSwitchingTo] = useState<string | null>(null);
  const [bootError, setBootError] = useState<ApiRequestError | null>(null);

  const boot = useCallback(async () => {
    setBootError(null);
    try {
      const list = await apiGet<OperatorListResponse>('/api/operators', null);
      setOperators(list.items);
      let stored: string | null = null;
      try {
        stored = window.localStorage.getItem(STORAGE_KEY);
      } catch {
        stored = null;
      }
      const initial = list.items.find((item) => item.id === stored) ?? list.items[0];
      if (!initial) {
        throw new Error('服务端未返回演示操作人');
      }
      const loaded = await apiGet<MeResponse>('/api/me', initial.id);
      setMe(loaded);
      try {
        window.localStorage.setItem(STORAGE_KEY, loaded.operator.id);
      } catch {
        // localStorage 不可用时仍可在当前页面使用。
      }
    } catch (error) {
      setBootError(asApiError(error));
    }
  }, []);

  useEffect(() => {
    void boot();
  }, [boot]);

  const switchTo = useCallback(async (operatorId: string) => {
    if (operatorId === me?.operator.id) {
      return;
    }
    setSwitchingTo(operatorId);
    try {
      const loaded = await apiGet<MeResponse>('/api/me', operatorId);
      setMe(loaded);
      try {
        window.localStorage.setItem(STORAGE_KEY, loaded.operator.id);
      } catch {
        // 忽略本地存储不可用
      }
    } finally {
      setSwitchingTo(null);
    }
  }, [me?.operator.id]);

  const value = useMemo<OperatorContextValue>(() => ({
    operators,
    me,
    operatorId: me?.operator.id ?? null,
    switchingTo,
    bootError,
    switchTo,
  }), [operators, me, switchingTo, bootError, switchTo]);

  return <OperatorContext.Provider value={value}>{children}</OperatorContext.Provider>;
}

export function useOperator(): OperatorContextValue {
  const value = useContext(OperatorContext);
  if (!value) {
    throw new Error('useOperator 必须在 OperatorProvider 内使用');
  }
  return value;
}

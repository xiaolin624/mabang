import type { ApiErrorBody } from './types';

/** 失败请求的客户端错误：保留服务端错误代码、大类与中文说明，供界面直接展示。 */
export class ApiRequestError extends Error {
  readonly status: number;
  readonly code: string;
  readonly category: string;
  readonly path: string | null;
  readonly details?: Record<string, unknown>;

  constructor(status: number, code: string, message: string, category: string, path?: string | null,
              details?: Record<string, unknown>) {
    super(message);
    this.name = 'ApiRequestError';
    this.status = status;
    this.code = code;
    this.category = category;
    this.path = path ?? null;
    this.details = details;
  }
}

export function asApiError(error: unknown): ApiRequestError {
  if (error instanceof ApiRequestError) {
    return error;
  }
  if (error instanceof DOMException && error.name === 'AbortError') {
    return new ApiRequestError(0, 'REQUEST_ABORTED', '请求已取消。', 'NETWORK');
  }
  return new ApiRequestError(0, 'NETWORK_ERROR', '无法连接本地服务，请确认后端已启动后重试。', 'NETWORK');
}

type Params = Record<string, string | number | boolean | null | undefined>;

export async function apiGet<T>(path: string, operatorId: string | null, params?: Params): Promise<T> {
  const url = new URL(path, window.location.origin);
  if (params) {
    Object.entries(params).forEach(([key, value]) => {
      if (value !== null && value !== undefined && value !== '') {
        url.searchParams.set(key, String(value));
      }
    });
  }
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (operatorId) {
    headers['X-Demo-Operator'] = operatorId;
  }

  let response: Response;
  try {
    response = await fetch(url.toString(), { headers });
  } catch {
    throw new ApiRequestError(0, 'NETWORK_ERROR', '无法连接本地服务，请确认后端已启动后重试。', 'NETWORK');
  }

  return parseResponse<T>(response);
}

/** 上传图片等 multipart 请求：设置演示操作人请求头，由浏览器生成 multipart boundary。 */
export async function apiPostMultipart<T>(path: string, operatorId: string | null, file: File,
                                          fieldName = 'image'): Promise<T> {
  const form = new FormData();
  form.append(fieldName, file);
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (operatorId) {
    headers['X-Demo-Operator'] = operatorId;
  }

  let response: Response;
  try {
    response = await fetch(new URL(path, window.location.origin).toString(), {
      method: 'POST',
      headers,
      body: form,
    });
  } catch {
    throw new ApiRequestError(0, 'NETWORK_ERROR', '无法连接本地服务，请确认后端已启动后重试。', 'NETWORK');
  }

  return parseResponse<T>(response);
}

async function parseResponse<T>(response: Response): Promise<T> {
  const text = await response.text();
  let payload: unknown = null;
  if (text) {
    try {
      payload = JSON.parse(text);
    } catch {
      payload = null;
    }
  }
  if (!response.ok) {
    const body = (payload ?? {}) as Partial<ApiErrorBody>;
    throw new ApiRequestError(
      response.status,
      body.code ?? 'HTTP_ERROR',
      body.message ?? `请求失败（HTTP ${response.status}）。`,
      body.category ?? 'UNKNOWN',
      body.path ?? null,
      body.details,
    );
  }
  return payload as T;
}

/** 写请求：仍由服务端根据 X-Demo-Operator 推导角色并校验权限，客户端不声明角色。 */
export async function apiPost<T>(path: string, operatorId: string | null, body: unknown): Promise<T> {
  const url = new URL(path, window.location.origin);
  const headers: Record<string, string> = {
    Accept: 'application/json',
    'Content-Type': 'application/json',
  };
  if (operatorId) {
    headers['X-Demo-Operator'] = operatorId;
  }

  let response: Response;
  try {
    response = await fetch(url.toString(), {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
    });
  } catch {
    throw new ApiRequestError(0, 'NETWORK_ERROR', '无法连接本地服务，请确认后端已启动后重试。', 'NETWORK');
  }

  const text = await response.text();
  let payload: unknown = null;
  if (text) {
    try {
      payload = JSON.parse(text);
    } catch {
      payload = null;
    }
  }
  if (!response.ok) {
    const errorBody = (payload ?? {}) as Partial<ApiErrorBody>;
    throw new ApiRequestError(
      response.status,
      errorBody.code ?? 'HTTP_ERROR',
      errorBody.message ?? `请求失败（HTTP ${response.status}）。`,
      errorBody.category ?? 'UNKNOWN',
      errorBody.path ?? null,
      errorBody.details,
    );
  }
  return payload as T;
}

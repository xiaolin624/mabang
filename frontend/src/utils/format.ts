/** 仅做展示格式化：把服务端 ISO 时间（Asia/Shanghai +08:00）展示为本地可读形式。 */
export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) {
    return '—';
  }
  const match = /^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2}:\d{2})/.exec(iso);
  if (match) {
    return `${match[1]} ${match[2]}`;
  }
  return iso;
}

export function displayOrDash(value: string | null | undefined): string {
  return value && value.trim() ? value : '—';
}

export function dataValueText(value: unknown, field?: string): string {
  if (value === null || value === undefined) return '未提供';
  if (typeof value !== 'string') return JSON.stringify(value, null, 2) ?? '未提供';
  const groups: Record<string, Record<string, string>> = {
    availability: { REUSABLE: '可复用', PENDING_CONFIRMATION: '待确认', UNAVAILABLE: '不可用', EXPIRED: '已过期' },
    cleanupStatus: { RETAINED: '仍保留', CLEANED: '已清理', UNKNOWN: '待确认' },
    verificationStatus: { DECLARED: '提交者声明', AGENT_REPORTED: 'Agent声明', VERIFIED: '已核验', FAILED: '核验失败' },
  };
  const aliases: Record<string, string> = {
    复用资格: 'availability',
    可用状态: 'availability',
    清理状态: 'cleanupStatus',
    核验状态: 'verificationStatus',
  };
  return groups[aliases[field || ''] || field || '']?.[value] ?? (value === '' ? '（空字符串）' : value);
}

export function dataParseLabel(state?: string): string {
  const labels: Record<string, string> = {
    READY: '解析完成',
    SUCCESS: '解析完成',
    PENDING: '等待解析',
    RUNNING: '解析中',
    FAILED: '解析失败',
    CANCELLED: '已取消',
  };
  return labels[state || ''] || '未确认';
}

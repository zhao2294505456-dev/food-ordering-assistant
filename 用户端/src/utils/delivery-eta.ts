// 后端日期均为 Asia/Shanghai；不依赖用户手机的时区解释无偏移日期。
export function etaTimestamp(value: string | null | undefined): number {
  return value ? Date.parse(value.replace(' ', 'T').replace(/(?:Z|[+-]\d\d:\d\d)$/, '') + '+08:00') : NaN
}
export function etaCountdown(start: string | null, end: string | null, now: number, closed: boolean) {
  if (closed) return { text: '拼单已结束，预计时间仅供历史查看', near: false, overdue: false }
  const from = etaTimestamp(start), to = etaTimestamp(end)
  if (!Number.isFinite(from) || !Number.isFinite(to)) return { text: '尚未填写预计送达时间', near: false, overdue: false }
  if (now > to) return { text: '已超过截图预计时间，请到美团核对；不代表已送达或已延误', near: false, overdue: true }
  if (now >= from && from !== to) return { text: `已进入预计时段，距时段结束约 ${Math.max(1, Math.ceil((to - now) / 60000))} 分钟`, near: true, overdue: false }
  const minutes = Math.max(0, Math.ceil((from - now) / 60000))
  return { text: `距预计${from === to ? '送达' : '时段开始'}还有 ${minutes} 分钟`, near: minutes <= 5, overdue: false }
}

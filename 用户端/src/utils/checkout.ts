import type { CheckoutPlatform, GroupDetail } from '@/types/group-order'

export const checkoutPlatforms = [
  { key: 'meituan' as const, name: '美团外卖', entry: 'https://waimai.meituan.com/', roots: ['meituan.com', 'dpurl.cn'] },
  { key: 'taobao' as const, name: '淘宝闪购', entry: 'https://h5.ele.me/', roots: ['ele.me', 'taobao.com', 'tb.cn'] },
]

export const groupStatusText = { OPEN: '找搭子中', READY: '待平台下单', ORDERED: '待补款核对与结束', COMPLETED: '拼单已结束', CANCELLED: '拼单已取消' }

export function normalizeCheckoutLink(text: string, platform: CheckoutPlatform): string {
  const config = checkoutPlatforms.find((item) => item.key === platform)
  if (!config) throw new Error('不支持的下单平台')
  return normalizeLinkWithRoots(text, config.roots, '店铺')
}

export function normalizeOrderShareLink(text: string): string {
  return normalizeLinkWithRoots(
    text,
    [...checkoutPlatforms.flatMap((item) => item.roots), 'jd.com', '3.cn'],
    '订单进度',
  )
}

function normalizeLinkWithRoots(text: string, roots: string[], label: string): string {
  if (!text.trim()) return ''
  if (text.length > 6000) throw new Error(`分享文案过长，请只粘贴${label}链接`)
  const cleaned = text.replace(/&amp;/g, '&').replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\u00a0/g, ' ')
  const urls = cleaned.match(/https?:\/\/[^\s<>"'`，。；！？、（）【】「」《》“”‘’￥¥]+/gi) || []
  for (const value of urls) {
    const candidate = value.replace(/[)\]}.!,;?]+$/, '')
    // 不依赖小程序环境是否提供 URL 类；仅接受官方 host 和标准端口。
    const match = candidate.match(/^(https?):\/\/([^/?#]+)([/?#].*)?$/i)
    const authority = match?.[2]?.toLowerCase() || ''
    const http = match?.[1]?.toLowerCase() === 'http'
    const host = authority.replace(http ? /:80$/ : /:443$/, '')
    if (!match || /[@\\:%]/.test(host) || !/^(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z0-9]+$/.test(host)
        || !roots.some((root) => host === root || host.endsWith('.' + root))
        || candidate.length > 2048 || /[\\\u0000-\u001f\u007f]/.test(candidate)
        || /%(?![a-f0-9]{2})/i.test(candidate) || /[\[\]{}|^]/.test(match[3] || '')) continue
    // 保留短链路径和所有参数，由浏览器访问；不通过后端展开重定向。
    return 'https://' + authority.replace(http ? /:80$/ : /$^/, '') + (match[3] || '')
  }
  throw new Error(`未找到所选平台的有效${label}链接，请粘贴美团、淘宝闪购或京东的官方分享链接；纯口令请在平台App选择复制链接`)
}

export function groupChecklist(detail: GroupDetail): string {
  const order = detail.order
  const lines = ['【校园拼单清单】', `店铺：${order.shopName}`, `需求：${order.demand}`,
    `共同取餐点：${order.pickupPoint}`, `参与者：${detail.members.map((m) => m.displayName).join('、')}`]
  if (order.status === 'CANCELLED') lines.unshift('【拼单已取消，仅供历史查看，请勿据此下单】')
  if (order.deadline) lines.push(`截止选餐：${order.deadline.replace('T', ' ')}`)
  if (detail.items?.length) {
    lines.push('【各人餐品，金额为参考价】')
    let total = 0
    for (const item of detail.items) {
      const cents = Math.round(item.unitPrice * 100) * item.quantity; total += cents
      lines.push(`${item.displayName}：${item.name}${item.specification ? '（' + item.specification + '）' : ''} ×${item.quantity}，参考单价¥${Number(item.unitPrice).toFixed(2)}，参考小计¥${(cents / 100).toFixed(2)}`)
    }
    lines.push(`餐品参考合计：¥${(total / 100).toFixed(2)}，未计共同优惠、包装费和配送费。`)
  }
  if (['ORDERED', 'COMPLETED'].includes(order.status)) {
    lines.push(`下单人登记的整单实付：¥${order.actualAmount}`, `订单尾号：${order.orderTail || '未填'}`)
  } else if (order.status !== 'CANCELLED') {
    lines.push('商品、优惠、配送费及每人承担金额，请在下单前与所有成员确认；最终以平台结算为准。')
  }
  return lines.join('\n')
}

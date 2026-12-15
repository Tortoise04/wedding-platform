// 金额展示口径：与商家端 Services.vue 的 money() 保持一致——
// 整数不补小数位、非整数固定两位、最多两位。非法或缺失值给 '—'。
// 例：1234.56 → "1,234.56"；1234.5 → "1,234.50"；29999 → "29,999"。
// 注意：只用于服务价格展示；订单/退款等金额展示口径不在此处改动。
export function priceText(v) {
  const n = Number(v)
  if (!Number.isFinite(n)) return '—'
  return n.toLocaleString('zh-CN', {
    minimumFractionDigits: Number.isInteger(n) ? 0 : 2,
    maximumFractionDigits: 2
  })
}

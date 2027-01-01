import { ref } from 'vue'

/** 人数 → 百分比（保留 1 位小数，夹在 [0.1, 100]）。base<=0 返回 null = 无法折算。 */
export function countToPercent (count: number | null | undefined, base: number): number | null {
  if (!base || base <= 0) return null
  const c = Number(count)
  if (!c || c <= 0) return null
  const capped = Math.min(c, base)
  return Math.min(100, Math.max(0.1, Math.round((capped * 1000) / base) / 10))
}

/** 百分比 → 人数（向上取整，夹在 [1, base]）。与后端 QualifyPolicy.convert 一致。 */
export function percentToCount (percent: number | null | undefined, base: number): number | null {
  if (!base || base <= 0) return null
  const p = Number(percent)
  if (!p || p <= 0) return null
  return Math.max(1, Math.min(base, Math.ceil((base * p) / 100)))
}

/**
 * 双向联动：改了人数或百分比中的一个，另一个立即算出。
 * @param target 承载 advanceCount / advancePercent 的对象（表单或批量新增表单）
 * @param edited 'count' | 'percent' —— 用户刚编辑的是哪一个
 * @param baseProvider 取当前基数（表单用表单自己的最大报名人数；批量修改用所选行的最大值）
 */
export function syncQualifyPair (
  target: { advanceCount?: number | null; advancePercent?: number | null },
  edited: 'count' | 'percent',
  baseProvider: () => number,
) {
  const base = baseProvider()
  if (edited === 'count') target.advancePercent = countToPercent(target.advanceCount, base)
  else target.advanceCount = percentToCount(target.advancePercent, base)
}

/**
 * 筛选链口径：筛选后百分比 ↔ 人数 双向折算。
 *
 * <p>分母（基数）有两种：最大报名人数（配置上限，表内可得）与实际报名人数。
 * 实际 = 最大则一样；实际 < 最大报名人数时由用户选，并把所用基数显示出来，绝不静默换分母。</p>
 */
export function useQualifyBase () {
  const qualifyBaseMode = ref<'max' | 'actual'>('max')

  /** 解析某行的折算基数；返回基数与一句可显示给用户的说明。 */
  function resolveQualifyBase (row: { maxParticipants?: number | null; approvedCount?: number | null }) {
    const max = Number(row.maxParticipants) > 0 ? Number(row.maxParticipants) : 0
    const actual = Number(row.approvedCount) > 0 ? Number(row.approvedCount) : 0
    if (qualifyBaseMode.value === 'actual' && actual > 0) {
      return { base: actual, label: `实际报名 ${actual} 人` }
    }
    if (max > 0) {
      const extra = actual > 0 && actual < max ? `（实际仅 ${actual} 人报名，按实际折算结果会不同）` : ''
      return { base: max, label: `最大报名 ${max} 人${extra}` }
    }
    if (actual > 0) return { base: actual, label: `实际报名 ${actual} 人` }
    return { base: 0, label: '无可用基数（未设最大报名人数、也没有已审核报名）' }
  }

  return { qualifyBaseMode, resolveQualifyBase, countToPercent, percentToCount, syncQualifyPair }
}

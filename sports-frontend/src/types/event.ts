/** 比赛项目字典（表格2）前后端共享视图类型。 */
export interface EventItem {
  id?: number
  name: string
  eventType: string
  gender: string
  gradeGroup: string | string[]
  maxParticipants: number
  description: string
  sortOrder: number
  enabled: boolean
  // 表格2 / 调度字段
  code?: string
  isTrack?: boolean
  laneCount?: number
  isTeam?: boolean
  teamSize?: number
  scheduleMode?: string
  /** 项目内并发人数（田赛工位数 / 径赛每组人数）；空 = 径赛按道次、田赛 1 人 */
  concurrency?: number
  /** 每组次人数（田赛单组同时进行人数 / 径赛单组人数）；空 = 按道次或 1 人 */
  groupSize?: number
  /** 田赛并行捆绑组（同字母同批并行）；空=自动编排 */
  bundleGroup?: string
  defaultVenue?: string
  defaultVenueCode?: string
  maxDurationMinutes?: number
  intervalMinutes?: number
  // 预赛淘汰字段（径赛 needHeats=true 时先预赛后晋级决赛）
  needHeats?: boolean
  advanceCount?: number
  /** 排名顺序（筛选链专用）：1=从大到小，0=从小到大；不进编排 */
  rankOrder?: number
  /** 筛选后剩下的百分比（与 advanceCount 二选一，百分比优先）；不进编排 */
  advancePercent?: number
  /** 已审核报名人数（后端回填的派生值，不入库）——双向折算选基数时要用 */
  approvedCount?: number
  maxPerHeat?: number
  /** 组次裁判数量：每个组次(heat/组/轮)需安排的裁判人数；0/空 = 不安排裁判 */
  refereesPerGroup?: number
  /** 抽签（随机道次）：开启后组内道次随机分配 */
  drawLots?: boolean
  // 趣味 / 合作 / 占道 调度开关与扩展字段
  funSports?: boolean
  cooperative?: boolean
  occupiesTrack?: boolean
  maxPerClass?: number
  perBatchMinutes?: number
}

export interface TemplateItem {
  name: string
  eventType: string
  gender: string
  category?: string
}

export interface TemplatePreset {
  id: number
  name: string
  note?: string
  templates: TemplateItem[]
  builtin?: boolean
  deleted?: boolean
}

export type QualifyBaseMode = 'max' | 'actual'

<template>
  <div class="ball-page">
    <el-card shadow="never" class="mb">
      <template #header>
        <div class="card-header">
          <span class="title">球类赛程编排</span>
          <span class="sub">赛制可由 AI 决策（format=auto），结构由规则引擎生成；可逐场标记胜负并查看积分榜</span>
        </div>
      </template>

      <el-form :model="form" label-width="120px" class="form">
        <el-form-item label="参赛队伍">
          <div class="teams">
            <div v-for="(t, i) in form.teams" :key="i" class="team-row">
              <el-input v-model="t.name" placeholder="队伍名（如 高三3班）" style="width: 200px" />
              <el-input-number v-model="t.strength" :min="0" :max="1" :step="0.05"
                               :precision="2" placeholder="实力 0~1" style="width: 130px" />
              <el-input v-model="t.unit" placeholder="所属单位（班）" style="width: 160px" />
              <el-input v-model="t.venuePref" placeholder="场地偏好" style="width: 110px" />
              <el-button type="danger" link @click="removeTeam(i)">删除</el-button>
            </div>
            <el-button size="small" @click="addTeam">+ 添加队伍</el-button>
            <span class="hint">实力用于「强队不相遇」的种子排序；缺省按 0.5 处理</span>
          </div>
        </el-form-item>

        <el-form-item label="赛制">
          <el-radio-group v-model="form.format">
            <el-radio-button label="auto">AI 决策</el-radio-button>
            <el-radio-button label="group">小组赛</el-radio-button>
            <el-radio-button label="round_robin">循环赛</el-radio-button>
            <el-radio-button label="knockout">淘汰赛</el-radio-button>
            <el-radio-button label="hybrid">混合</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="时间目标">
          <el-select v-model="form.daysLimit" style="width: 260px">
            <el-option :value="-1" label="尽可能压缩工期（-1）" />
            <el-option :value="0" label="不限制总天数（0）" />
            <el-option :value="2" label="必须在 2 天内（2）" />
            <el-option :value="3" label="必须在 3 天内（3）" />
            <el-option :value="4" label="必须在 4 天内（4）" />
          </el-select>
          <span class="hint">与模型契约一致：>=1 硬约束 / 0 不限 / -1 最小化</span>
        </el-form-item>

        <el-form-item label="其它参数">
          <el-input-number v-model="form.groups" :min="2" :max="8" placeholder="小组数" style="width: 120px" />
          <el-input-number v-model="form.advancePerGroup" :min="1" :max="4" placeholder="每组晋级" style="width: 130px" />
          <el-input-number v-model="form.minutesPerMatch" :min="10" :max="240" :step="10" placeholder="单场分钟" style="width: 130px" />
          <el-checkbox v-model="form.doubleLeg" style="margin-left: 16px">双回合</el-checkbox>
        </el-form-item>

        <el-form-item label="可用场地">
          <el-input v-model="form.venuesText" placeholder="场地名，逗号分隔（默认 场地A,场地B）" style="width: 320px" />
          <span class="hint">二次编排会按这些场地并行分配时间槽</span>
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :loading="loading" @click="run">生成赛程</el-button>
          <el-button :disabled="!result" @click="runResecond">淘汰赛二次编排</el-button>
          <el-button v-if="result" @click="exportCsv">导出 CSV</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="advice && advice.degraded" type="warning" show-icon :closable="false"
              class="mb" :title="'AI 不可用，已回退默认赛制' + (advice.reason ? '：' + advice.reason : '')" />

    <el-collapse v-if="advice && advice.recommendedFormat" v-model="activePanels" class="mb">
      <el-collapse-item name="ai" title="AI 决策明细（点击展开 / 收起）">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="推荐赛制">
            <el-tag type="success">{{ advice.recommendedFormat }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="预计天数">{{ advice.daysEstimate ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="总场次">{{ result?.matchCount ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="赛制打分" :span="3">
            <el-tag v-for="(v, k) in advice.formatLogits" :key="k" class="tag-item" type="info">
              {{ k }}: {{ v }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="种子顺序" :span="3">
            <span class="seed">{{ (advice.seedOrder || []).join(' → ') }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="模型关注的约束" :span="3">
            <el-tag v-for="(v, k) in topTasks(advice.taskWeights)" :key="k" class="tag-item">
              {{ k }} {{ v }}
            </el-tag>
          </el-descriptions-item>
        </el-descriptions>
      </el-collapse-item>
    </el-collapse>

    <el-card v-if="result" shadow="never" class="mb">
      <template #header>
        <div class="card-header">
          <span class="title">对阵表（{{ result.format }}）</span>
          <span class="sub">{{ result.matchCount }} 场 / {{ result.rounds || '-' }} 轮 · 已录入 {{ markedCount }} 场结果</span>
        </div>
      </template>
      <el-table :data="pagedMatches" size="small" border stripe height="420">
        <el-table-column prop="round" label="轮次" width="70" />
        <el-table-column prop="group" label="小组" width="80" />
        <el-table-column label="主队" min-width="110">
          <template #default="{ row }">{{ row.home }}<el-tag v-if="winnerOf(row) === 'home'" type="success" size="small" class="win-tag">胜</el-tag></template>
        </el-table-column>
        <el-table-column label="客队" min-width="110">
          <template #default="{ row }">{{ row.away }}<el-tag v-if="winnerOf(row) === 'away'" type="success" size="small" class="win-tag">胜</el-tag></template>
        </el-table-column>
        <el-table-column prop="leg" label="回合" width="60" />
        <el-table-column label="天次" width="70" align="center">
          <template #default="{ row }">{{ row.day != null ? ('第' + row.day + '天') : '-' }}</template>
        </el-table-column>
        <el-table-column label="时间" width="130" align="center">
          <template #default="{ row }">{{ row.startTime ? (row.startTime + '-' + row.endTime) : '-' }}</template>
        </el-table-column>
        <el-table-column label="场地" width="100" align="center">
          <template #default="{ row }">{{ row.venue || '-' }}</template>
        </el-table-column>
        <el-table-column label="结果" width="100" align="center">
          <template #default="{ row }">
            <span v-if="winnerOf(row) === 'draw'" class="sub">平局</span>
            <span v-else class="sub">{{ winnerOf(row) ? '已录入' : '待定' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button link type="primary" @click="openWinnerDialog(row)">{{ winnerOf(row) ? '修改结果' : '标记胜方' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-if="result.matches.length > 20" v-model:current-page="page"
                     :page-size="20" :total="result.matches.length" layout="total, prev, pager, next"
                     style="margin-top: 10px; justify-content: flex-end" />
    </el-card>

    <el-collapse v-if="result && standings.length" v-model="activePanels" class="mb">
      <el-collapse-item name="standings" title="战绩积分榜（胜 3 分 / 平 1 分，点击展开）">
        <div class="standings-head">
          <el-button link type="danger" size="small" @click="clearWinners">清空比赛结果</el-button>
        </div>
        <el-table :data="standings" size="small" border stripe>
          <el-table-column type="index" label="#" width="50" align="center" />
          <el-table-column prop="team" label="队伍" min-width="140" />
          <el-table-column prop="played" label="已赛" width="80" align="center" />
          <el-table-column prop="win" label="胜" width="70" align="center" />
          <el-table-column prop="draw" label="平" width="70" align="center" />
          <el-table-column prop="loss" label="负" width="70" align="center" />
          <el-table-column prop="points" label="积分" width="80" align="center" />
        </el-table>
      </el-collapse-item>
    </el-collapse>

    <el-dialog v-model="winnerDialog" :title="'标记赛果 · ' + (winnerTarget?.home || '') + ' vs ' + (winnerTarget?.away || '')" width="360px">
      <el-radio-group v-model="winnerChoice" class="winner-choices">
        <el-radio value="home">{{ winnerTarget?.home }} 胜</el-radio>
        <el-radio value="draw">平局</el-radio>
        <el-radio value="away">{{ winnerTarget?.away }} 胜</el-radio>
      </el-radio-group>
      <template #footer>
        <el-button @click="winnerDialog = false">取消</el-button>
        <el-button type="primary" @click="confirmWinner">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const loading = ref(false)
const result = ref(null)
const advice = ref(null)
const page = ref(1)
const winners = ref({})
const winnerDialog = ref(false)
const winnerTarget = ref(null)
const winnerChoice = ref('home')
const resecondSeq = ref(0)
const activePanels = ref(['ai', 'standings'])

const form = reactive({
  teams: [
    { name: '高三1班', strength: 0.9, unit: '高三1班', venuePref: 'A' },
    { name: '高三2班', strength: 0.75, unit: '高三2班', venuePref: 'A' },
    { name: '高二1班', strength: 0.6, unit: '高二1班', venuePref: 'B' },
    { name: '高二2班', strength: 0.45, unit: '高二2班', venuePref: 'B' }
  ],
  format: 'auto',
  groups: 2,
  advancePerGroup: 2,
  doubleLeg: false,
  minutesPerMatch: 40,
  daysLimit: 0,
  venuesText: ''
})

const matchKey = (m) => [m.round, m.group || '', m.home, m.away, m.leg || 1].join('|')
const winnerOf = (m) => winners.value[matchKey(m)] || null
const markedCount = computed(() => Object.keys(winners.value).length)

const pagedMatches = computed(() => {
  const ms = result.value?.matches || []
  return ms.slice((page.value - 1) * 20, page.value * 20)
})

const standings = computed(() => {
  const map = new Map()
  const ensure = (name) => {
    if (!name) return null
    if (!map.has(name)) map.set(name, { team: name, played: 0, win: 0, draw: 0, loss: 0, points: 0, diff: 0 })
    return map.get(name)
  }
  for (const m of (result.value?.matches || [])) {
    const w = winnerOf(m)
    if (!w) continue
    const h = ensure(m.home), a = ensure(m.away)
    if (!h || !a) continue
    h.played++; a.played++
    if (w === 'draw') { h.draw++; a.draw++; h.points++; a.points++ }
    else if (w === 'home') { h.win++; a.loss++; h.points += 3 }
    else { a.win++; h.loss++; a.points += 3 }
  }
  return [...map.values()].sort((x, y) => y.points - x.points || y.win - x.win || x.team.localeCompare(y.team))
})

function addTeam() {
  form.teams.push({ name: '', strength: 0.5, unit: '', venuePref: 'A' })
}
function removeTeam(i) {
  form.teams.splice(i, 1)
}
function topTasks(taskWeights) {
  if (!taskWeights) return []
  return Object.entries(taskWeights).sort((a, b) => b[1] - a[1]).slice(0, 5)
}
function openWinnerDialog(row) {
  winnerTarget.value = row
  winnerChoice.value = winnerOf(row) || 'home'
  winnerDialog.value = true
}
function confirmWinner() {
  if (!winnerTarget.value) return
  winners.value = { ...winners.value, [matchKey(winnerTarget.value)]: winnerChoice.value }
  winnerDialog.value = false
  ElMessage.success('赛果已记录，积分榜已更新')
}
function clearWinners() {
  winners.value = {}
  ElMessage.success('已清空赛果')
}

async function run() {
  if (!form.teams.length || form.teams.some(t => !t.name)) {
    ElMessage.warning('请先填好队伍名')
    return
  }
  loading.value = true
  try {
    const res = await request.post('/ball/arrange', {
      teams: form.teams.map(t => ({
        name: t.name,
        strength: t.strength ?? 0.5,
        unit: t.unit || '',
        venuePref: t.venuePref || 'A'
      })),
      format: form.format,
      groups: form.groups,
      advancePerGroup: form.advancePerGroup,
      doubleLeg: form.doubleLeg,
      minutesPerMatch: form.minutesPerMatch,
      daysLimit: form.daysLimit,
      ai: true
    })
    const data = res.data || res
    result.value = data
    advice.value = data.aiAdvice || null
    winners.value = {}
    resecondSeq.value = 0
    page.value = 1
    ElMessage.success(`已生成 ${data.matchCount} 场（${data.format}）`)
  } catch (e) {
    ElMessage.error('生成失败：' + (e?.message || e))
  } finally {
    loading.value = false
  }
}

async function runResecond() {
  if (!result.value?.matches?.length) return
  try {
    const res = await request.post('/ball/resecond', {
      format: form.format === 'auto' ? (result.value.format || 'knockout') : form.format,
      groups: form.groups,
      advancePerGroup: form.advancePerGroup,
      doubleLeg: form.doubleLeg,
      daysLimit: form.daysLimit,
      minutesPerMatch: form.minutesPerMatch,
      venues: form.venuesText.split(/[,，]/).map(s => s.trim()).filter(Boolean),
      matches: result.value.matches,
      resecondSeq: ++resecondSeq.value
    })
    const data = res.data || res
    if (Array.isArray(data.matches)) {
      result.value = { ...result.value, ...data }
      ElMessage.success(data.note || '已重新分配时间槽与场地')
    } else {
      ElMessage.warning('二次编排未返回对阵表')
    }
  } catch (e) {
    ElMessage.error('二次编排失败：' + (e?.response?.data?.message || e?.message || e))
  }
}

function exportCsv() {
  const ms = result.value?.matches || []
  if (!ms.length) return
  const head = '轮次,小组,主队,客队,回合,天次,时段,时间,场地,赛果'
  const body = ms.map(m => {
    const w = winnerOf(m)
    const outcome = w === 'home' ? m.home : w === 'away' ? m.away : w === 'draw' ? '平局' : '待定'
    return [m.round, m.group || '', m.home, m.away, m.leg || 1,
      m.day != null ? ('第' + m.day + '天') : '', m.timeSlot || '',
      m.startTime && m.endTime ? (m.startTime + '-' + m.endTime) : '', m.venue || '', outcome].join(',')
  })
  const blob = new Blob(['\uFEFF' + [head, ...body].join('\n')], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `球类赛程_${result.value.format}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
}
</script>

<style scoped>
.ball-page { padding: 12px; }
.mb { margin-bottom: 12px; }
.card-header { display: flex; align-items: baseline; gap: 12px; flex-wrap: wrap; }
.title { font-weight: 600; color: var(--text-primary); }
.sub { color: var(--text-muted); font-size: 12px; }
.teams { display: flex; flex-direction: column; gap: 8px; width: 100%; }
.team-row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.hint { color: var(--text-muted); font-size: 12px; margin-left: 8px; }
.tag-item { margin-right: 6px; }
.seed { font-family: monospace; font-size: 12px; word-break: break-all; }
.win-tag { margin-left: 6px; }
.winner-choices { display: flex; flex-direction: column; gap: 12px; }
.standings-head { display: flex; justify-content: flex-end; margin-bottom: 6px; }
:deep(.el-collapse-item__header) { font-weight: 600; color: var(--text-primary); }
:deep(.el-collapse) { border: 1px solid var(--border-light); border-radius: 10px; padding: 0 12px; background: var(--bg-elevated); }
</style>

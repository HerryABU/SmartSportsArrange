<template>
      <el-tab-pane v-if="authStore.isAdmin" label="数据库迁移" name="database">
        <el-card shadow="never">
          <template #header><span>数据库迁移（WordPress / Discuz 风格向导）</span></template>

          <!-- 当前数据库信息 -->
          <el-alert type="info" :closable="false" show-icon style="margin-bottom:20px">
            <template #title>
              当前数据库：<b>{{ currentDb.type || '加载中…' }}</b>
              <span v-if="currentDb.url"> · {{ currentDb.url }}</span>
              <span v-if="currentDb.tableCount !== undefined"> · {{ currentDb.tableCount }} 张表</span>
              <el-tag v-if="currentDb.hasExternalConfig" type="warning" size="small" style="margin-left:8px">已配置外部连接（重启后生效）</el-tag>
            </template>
          </el-alert>

          <el-steps :active="step" finish-status="success" align-center style="margin-bottom:28px">
            <el-step title="选择目标" />
            <el-step title="连接参数" />
            <el-step title="测试连接" />
            <el-step title="执行迁移" />
          </el-steps>

          <!-- Step 0：选择目标数据库类型 -->
          <div v-if="step === 0">
            <div class="target-cards">
              <div v-for="t in targetTypes" :key="t.type" class="target-card"
                   :class="{ on: targetForm.type === t.type }" @click="selectTargetType(t.type)">
                <div class="target-name">{{ t.label }}</div>
                <div class="target-desc">{{ t.desc }}</div>
              </div>
            </div>
            <el-button type="primary" @click="step = 1">下一步</el-button>
          </div>

          <!-- Step 1：填写连接参数 -->
          <el-form v-if="step === 1" :model="targetForm" label-width="120px" style="max-width:520px">
            <template v-if="targetForm.type === 'mysql' || targetForm.type === 'postgres'">
              <el-form-item label="主机地址">
                <el-input v-model="targetForm.host" placeholder="localhost / 127.0.0.1" />
              </el-form-item>
              <el-form-item label="端口">
                <el-input v-model="targetForm.port" :placeholder="targetForm.type === 'postgres' ? '5432' : '3306'" />
              </el-form-item>
              <el-form-item label="数据库名">
                <el-input v-model="targetForm.database" :placeholder="targetForm.type === 'postgres' ? 'sports_meet' : 'sports'" />
              </el-form-item>
              <el-form-item label="用户名">
                <el-input v-model="targetForm.username" :placeholder="targetForm.type === 'postgres' ? 'postgres' : 'root'" />
              </el-form-item>
              <el-form-item label="密码">
                <el-input v-model="targetForm.password" type="password" show-password placeholder="数据库密码" />
              </el-form-item>
            </template>
            <template v-else-if="targetForm.type === 'sqlite'">
              <el-form-item label="数据库文件">
                <el-input v-model="targetForm.file" placeholder="./sports_meet.db" />
              </el-form-item>
              <div class="rule-desc">SQLite 单文件数据库，无需服务器连接，填写文件路径即可。</div>
            </template>
            <div style="margin-top:8px">
              <el-button @click="step = 0">上一步</el-button>
              <el-button type="primary" :loading="testing" @click="doTestConnection">测试连接</el-button>
            </div>
          </el-form>

          <!-- Step 2：测试连接结果 -->
          <div v-if="step === 2">
            <el-result :icon="testResult.ok ? 'success' : 'error'"
                       :title="testResult.ok ? '连接成功' : '连接失败'"
                       :sub-title="testResult.message">
              <template #extra>
                <el-button @click="step = 1">返回修改</el-button>
                <el-button v-if="testResult.ok" type="warning" @click="step = 3">继续迁移</el-button>
              </template>
            </el-result>
          </div>

          <!-- Step 3：执行迁移 -->
          <div v-if="step === 3">
            <el-alert type="warning" :closable="false" show-icon
              title="迁移前将自动备份源数据库；迁移过程只读源库、写入目标库，失败可自动回滚。迁移完成后需重启应用以切换连接。"
              style="margin-bottom:16px" />

            <div v-if="!migrating">
              <el-button type="danger" :loading="startingMigration" @click="startMigration">开始迁移</el-button>
              <el-button @click="step = 0">取消</el-button>
            </div>
            <div v-else>
              <div class="mg-head">
                <span class="mg-pct"
                      :class="{ 'is-done': migration.status === 'completed', 'is-fail': migration.status === 'failed' }">
                  {{ migration.progress || 0 }}%
                </span>
                <span class="mg-step">当前步骤：{{ migration.step || '准备中…' }}</span>
              </div>
              <el-progress :percentage="migration.progress || 0" :stroke-width="14" :show-text="false"
                           :status="migration.status === 'failed' ? 'exception' : (migration.status === 'completed' ? 'success' : '')" />

              <div class="mg-stats">
                <div class="mg-stat">
                  <span class="mg-k">数据表</span>
                  <span class="mg-v">{{ migration.totalTables || '—' }}<i>张</i></span>
                </div>
                <div class="mg-stat">
                  <span class="mg-k">已迁移数据</span>
                  <span class="mg-v">{{ migration.rowsDone || 0 }}<i>/ {{ migration.rowsTotal || '—' }} 行 · {{ rowProgressPercent }}%</i></span>
                </div>
                <div class="mg-stat">
                  <span class="mg-k">已用时</span>
                  <span class="mg-v">{{ formatDuration(migration.elapsedMs) }}</span>
                </div>
                <div class="mg-stat">
                  <span class="mg-k">预计剩余</span>
                  <span class="mg-v">{{ etaText }}</span>
                </div>
              </div>

              <div class="migration-log" ref="migrationLogEl" v-if="migration.logs && migration.logs.length">
                <div v-for="(l, i) in migration.logs" :key="i" class="log-line">{{ l }}</div>
              </div>

              <el-alert v-if="migration.status === 'completed'" type="success" :closable="false" show-icon
                        :title="migration.message" style="margin-top:12px">
                <template #default>
                  <p style="margin:0">{{ migration.message }}</p>
                  <p style="margin:6px 0 0;font-size:12px">
                    共迁移 <b>{{ migration.rowsDone || 0 }}</b> 行、<b>{{ migration.totalTables || 0 }}</b> 张表，
                    耗时 <b>{{ formatDuration(migration.elapsedMs) }}</b>。
                    请重启应用以切换到新数据库（可运行 <code>.\start.ps1</code> 重启）。
                  </p>
                </template>
              </el-alert>
              <el-alert v-if="migration.status === 'failed'" type="error" :closable="false" show-icon
                        :title="'迁移失败：' + (migration.message || '未知错误')" style="margin-top:12px" />
            </div>
          </div>
        </el-card>
      </el-tab-pane>
</template>

<script setup>
import { ref, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { useDbMigration } from '@/composables/settings/useDbMigration'

const {
  currentDb, targetTypes, step, targetForm, testing, testResult,
  startingMigration, migrating, migration,
  rowProgressPercent, formatDuration, etaText,
  selectTargetType, fetchDbMigrationInfo, doTestConnection, startMigration, stopPolling
} = useDbMigration()

/** 迁移日志自动滚到最新一行，省去长迁移里用户手动翻到底 */
const migrationLogEl = ref(null)
watch(() => migration.logs.length, async () => {
  await nextTick()
  const el = migrationLogEl.value
  if (el) el.scrollTop = el.scrollHeight
})

onMounted(fetchDbMigrationInfo)
onBeforeUnmount(stopPolling)
</script>

<style scoped>
.target-cards { display:flex; gap:16px; margin-bottom:20px; flex-wrap:wrap; }
.target-card { flex:1; min-width:200px; padding:20px 16px; border:2px solid #e4e7ed; border-radius:12px; cursor:pointer; transition:all .2s; background: var(--bg-subtle); }
.target-card:hover { border-color:#93c5fd; background:var(--tint-primary); }
.target-card.on { border-color:#409eff; background:var(--tint-primary); box-shadow:0 2px 12px rgba(64,158,255,.18); }
.target-name { font-size:16px; font-weight:700; color: var(--text-primary); margin-bottom:8px; }
.target-desc { font-size:12px; color: var(--text-muted); line-height:1.6; }
.rule-desc { font-size:12px; color: var(--text-muted); margin-left:8px; }
.migration-log { max-height:260px; overflow-y:auto; background:#0f172a; color:#a5f3fc; border-radius:8px; padding:12px 14px; font-family:Consolas,Monaco,monospace; font-size:12px; margin-top:12px; }
.mg-head { display:flex; align-items:baseline; gap:12px; margin-bottom:10px; }
.mg-pct { font-size:26px; font-weight:600; color: var(--text-primary); line-height:1; }
.mg-pct.is-done { color:#67c23a; }
.mg-pct.is-fail { color:#f56c6c; }
.mg-step { flex:1; color: var(--text-secondary); font-size:13px; }
.mg-stats { display:flex; flex-wrap:wrap; gap:10px; margin:14px 0 0; }
.mg-stat { flex:1 1 150px; min-width:150px; background: var(--bg-subtle); border: 1px solid var(--border-light); border-radius:8px; padding:10px 12px; }
.mg-k { display:block; color: var(--text-muted); font-size:12px; margin-bottom:6px; }
.mg-v { display:block; color: var(--text-primary); font-size:17px; font-weight:600; line-height:1.2; }
.mg-v i { display:block; font-style:normal; font-size:11px; font-weight:400; color: var(--text-muted); margin-top:4px; }
.log-line { line-height:1.7; white-space:pre-wrap; word-break:break-all; }
</style>

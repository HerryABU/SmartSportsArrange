<template>
  <div class="settings-page" v-loading="loading">
    <!-- 页面头 -->
    <div class="pg-head rise-in">
      <div class="pg-titles">
        <span class="pg-ico">⚙️</span>
        <div>
          <h3 class="pg-title">系统设置</h3>
          <p class="pg-desc">{{ showServerOps ? '数据库迁移 · 数据库备份 · 健康检查 · 操作审计 · AI 助手' : '基本信息 · 积分规则 · 号码簿 · 年级管理 · 编排规则' }}</p>
        </div>
      </div>
      <div class="pg-actions">
        <span class="chip" style="background:var(--tint-success);color:var(--accent-green-text)">配置即保存，所见即所得</span>
      </div>
    </div>
    <el-tabs v-model="activeTab" :tab-position="isMobile ? 'top' : 'left'">
      <!-- Basic Settings -->
      <el-tab-pane v-if="showBusiness" label="基本设置" name="basic">
        <el-card shadow="never">
          <template #header><span>运动会基本信息</span></template>
          <el-form :model="basicForm" label-width="120px" style="max-width: 600px">
            <el-form-item label="运动会名称">
              <el-input v-model="basicForm.name" placeholder="请输入运动会名称" />
            </el-form-item>
            <el-form-item label="举办日期">
              <el-date-picker v-model="basicForm.dateRange" type="daterange" range-separator="至"
                start-placeholder="开始日期" end-placeholder="结束日期" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
            <el-form-item label="举办地点">
              <el-input v-model="basicForm.location" placeholder="请输入举办地点" />
            </el-form-item>
            <el-form-item label="主办单位">
              <el-input v-model="basicForm.organizer" placeholder="请输入主办单位" />
            </el-form-item>
            <el-form-item label="当前状态">
              <el-select v-model="basicForm.status" style="width: 100%">
                <el-option label="筹备中" value="PREPARING" />
                <el-option label="报名中" value="REGISTERING" />
                <el-option label="进行中" value="IN_PROGRESS" />
                <el-option label="已结束" value="FINISHED" />
              </el-select>
            </el-form-item>

            <el-divider content-position="left">🌐 服务运行</el-divider>
            <el-form-item label="服务端口">
              <el-input-number v-model="appConfig.port" :min="1" :max="65535" controls-position="right" style="width:200px" />
              <span class="rule-desc">自定义应用访问端口，保存后重启生效（当前端口 {{ currentPort }}）</span>
            </el-form-item>
            <el-form-item label="网络绑定">
              <el-select v-model="appConfig.bindMode" style="width:220px">
                <el-option label="全部网卡（默认）" value="all" />
                <el-option label="仅 IPv4 (0.0.0.0)" value="ipv4" />
                <el-option label="IPv6 双栈 (::)" value="ipv6" />
                <el-option label="仅本机 (127.0.0.1)" value="localhost" />
                <el-option label="指定网卡 IP" value="ip" />
              </el-select>
              <el-input v-if="appConfig.bindMode === 'ip'" v-model="appConfig.host" placeholder="如 192.168.1.10"
                        style="width:200px;margin-left:8px" />
              <span class="rule-desc">选择服务监听的网络栈，保存后重启生效</span>
            </el-form-item>
            <el-form-item label="访问地址">
              <el-input :model-value="previewAccessUrl" disabled style="max-width:340px" />
            </el-form-item>

            <el-form-item>
              <el-button type="primary" data-guide="settings-basic" @click="saveBasic">保存设置</el-button>
              <el-button type="warning" plain @click="saveAppConfig">保存端口配置</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-tab-pane>

      <!-- Scoring Rules -->
      <el-tab-pane v-if="showBusiness" label="积分规则" name="scoring">
        <SettingsScoringRules />
      </el-tab-pane>


      <!-- Number Rule -->
      <el-tab-pane v-if="showBusiness" label="号码簿规则" name="number">
        <SettingsNumberRule />
      </el-tab-pane>


      <!-- Arrange Rule -->
      <el-tab-pane v-if="showBusiness" label="编排规则" name="arrange">
        <SettingsArrangeRules />
      </el-tab-pane>


      <!-- Grade Settings -->
      <el-tab-pane v-if="showBusiness" label="年级设置" name="grade">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>年级组设置</span>
              <el-button type="primary" size="small" @click="openAddGrade">新增年级</el-button>
            </div>
          </template>
          <el-table :data="gradeList" border stripe>
            <el-table-column prop="name" label="年级名称" />
            <el-table-column prop="sortOrder" label="排序" width="100" />
            <el-table-column label="操作" width="150">
              <template #default="{ row }">
                <el-button type="primary" size="small" link @click="openEditGrade(row)">编辑</el-button>
                <el-button type="danger" size="small" link @click="deleteGradeItem(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>

      <!-- 批量创建 — 仅管理员可见 -->
      <el-tab-pane v-if="showManage" label="批量创建" name="batch">
        <!-- 批量导入中心：管理员四类名单导入入口（班主任 / 学生 / 体育老师 / 裁判） -->
        <el-card shadow="never" style="margin-bottom:16px">
          <template #header><span>📥 批量导入中心（班主任名单 · 学生名单 · 体育老师 · 裁判）</span></template>
          <el-table :data="importEntries" size="small">
            <el-table-column label="导入对象" prop="name" width="140" />
            <el-table-column label="说明" prop="desc" />
            <el-table-column label="入口" width="200">
              <template #default="{ row }">
                <el-button size="small" type="primary" plain @click="gotoImport(row)">{{ row.action }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
        <el-row :gutter="16">
          <!-- 批量创建班级 -->
          <el-col :span="12">
            <el-card shadow="never">
              <template #header><span>🏫 批量创建班级</span></template>
              <el-form label-width="100px">
                <el-form-item label="年级选择">
                  <el-collapse v-model="gradeActiveNames" style="width:100%">
                    <el-collapse-item v-for="grp in gradeGroups" :key="grp.label" :name="grp.label" :title="grp.label">
                      <el-checkbox-group v-model="batchClass.grades">
                        <el-checkbox v-for="g in grp.grades" :key="g" :label="g" :value="g" style="margin-right:12px" />
                      </el-checkbox-group>
                      <el-button size="small" link type="primary" @click.stop="selectGroup(grp)">全选</el-button>
                      <el-button size="small" link type="warning" @click.stop="deselectGroup(grp)">取消</el-button>
                    </el-collapse-item>
                  </el-collapse>
                </el-form-item>
                <el-form-item label="班级范围">
                  <el-input-number v-model="batchClass.from" :min="1" :max="30" size="small" controls-position="right" /> —
                  <el-input-number v-model="batchClass.to" :min="1" :max="30" size="small" controls-position="right" /> 班
                </el-form-item>
                <el-form-item label="班主任密码">
                  <el-input v-model="batchClass.defaultPwd" placeholder="默认123456" size="small" />
                  <span style="font-size:11px;color:#909399">每个班级自动生成班主任账号 (ct_高一1, ct_高一2...)</span>
                </el-form-item>
                <el-form-item>
                  <el-button type="primary" @click="doBatchCreateClass" :loading="batchClass.loading">
                    批量创建班级
                  </el-button>
                </el-form-item>
              </el-form>
            </el-card>
          </el-col>

          <!-- 批量创建用户 -->
          <el-col :span="12">
            <el-card shadow="never">
              <template #header><span>👥 批量创建用户</span></template>
              <el-form label-width="100px">
                <el-form-item label="用户角色">
                  <el-select v-model="batchUser.role" style="width:100%">
                    <el-option label="体育老师" value="TEACHER" />
                    <el-option label="班主任" value="CLASS_TEACHER" />
                    <el-option label="学生" value="STUDENT" />
                  </el-select>
                </el-form-item>
                <el-form-item label="创建数量">
                  <el-input-number v-model="batchUser.count" :min="1" :max="100" size="small" />
                </el-form-item>
                <el-form-item label="用户名前缀">
                  <el-input v-model="batchUser.prefix" placeholder="如 teacher_" size="small" />
                </el-form-item>
                <el-form-item label="默认密码">
                  <el-input v-model="batchUser.password" placeholder="123456" size="small" />
                </el-form-item>
                <el-form-item>
                  <el-button type="primary" @click="doBatchCreateUser" :loading="batchUser.loading">
                    批量创建用户
                  </el-button>
                </el-form-item>
              </el-form>
            </el-card>
          </el-col>
        </el-row>
      </el-tab-pane>

      <!-- User Management — 仅管理员可见，按角色分类Tab -->
      <el-tab-pane v-if="showManage" label="用户管理" name="users">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>系统用户 (共 {{ userList.length }} 人)</span>
              <div class="header-actions">
                <el-button type="primary" size="small" @click="openAddUser">新增用户</el-button>
                <el-upload :with-credentials="true" :action="userImportUrl" :headers="uploadHeaders" :show-file-list="false" accept=".xlsx,.xls" :on-success="onUserImportSuccess" style="display:inline-block;margin-left:6px">
                  <el-button type="success" size="small" data-guide="users-import"><el-icon><Upload /></el-icon> 导入Excel</el-button>
                </el-upload>
                <el-button size="small" @click="downloadUserTemplate" style="margin-left:4px" plain><el-icon><DocumentCopy /></el-icon> 下载模板</el-button>
              </div>
            </div>
          </template>

          <el-tabs v-model="userRoleTab" @tab-change="onUserTabChange">
            <el-tab-pane v-for="rt in userRoleTabs" :key="rt.key" :name="rt.key">
              <template #label><span>{{ rt.icon }} {{ rt.label }} <el-tag size="small" style="margin-left:6px">{{ rt.count }}</el-tag></span></template>
            </el-tab-pane>
          </el-tabs>

          <!-- 班主任 Tab：可展开查看班级学生 -->
          <el-table v-if="userRoleTab==='CLASS_TEACHER'" :data="filteredUsers" border stripe row-key="id" @expand-change="onTeacherExpand">
            <el-table-column type="expand">
              <template #default="{row}">
                <div v-loading="expandLoading===row.id" style="padding:8px 24px">
                  <h4 style="margin:0 0 8px">{{ getTeacherClassName(row) }} — 学生列表 ({{ getTeacherStudents(row).length }}人)</h4>
                  <el-table :data="getTeacherStudents(row)" border size="small" v-if="getTeacherStudents(row).length">
                    <el-table-column prop="name" label="姓名" />
                    <el-table-column prop="studentId" label="学号" />
                    <el-table-column label="性别" width="60"><template #default="{row:r}">{{ r.gender==='M'?'男':r.gender==='F'?'女':'—' }}</template></el-table-column>
                    <el-table-column prop="grade" label="年级" width="80" />
                    <el-table-column prop="number" label="号码" width="100" />
                  </el-table>
                  <el-empty v-else description="该班级暂无学生" :image-size="40" />
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="username" label="用户名" /><el-table-column prop="realName" label="姓名(班主任)" />
            <el-table-column prop="role" label="角色"><template #default="{row}"><el-tag size="small" type="warning">{{roleLabel(row.role)}}</el-tag></template></el-table-column>
            <el-table-column label="管辖班级" width="140"><template #default="{row}"><el-tag size="small" effect="plain">{{ getTeacherClassName(row) }}</el-tag></template></el-table-column>
            <el-table-column prop="phone" label="电话" />
            <el-table-column label="操作" width="210"><template #default="{row}">
              <el-button type="primary" size="small" link @click="editUser(row)">编辑</el-button>
              <el-button type="warning" size="small" link @click="resetPassword(row)">重置密码</el-button>
              <el-button type="danger" size="small" link @click="deleteUser(row)">删除</el-button>
            </template></el-table-column>
          </el-table>

          <!-- 其他角色 Tab：普通平面表格 -->
          <el-table v-else :data="filteredUsers" border stripe>
            <el-table-column prop="username" label="用户名" /><el-table-column prop="realName" label="姓名" />
            <el-table-column prop="role" label="角色"><template #default="{row}"><el-tag size="small">{{roleLabel(row.role)}}</el-tag></template></el-table-column>
            <el-table-column prop="phone" label="电话" />
            <el-table-column label="操作" width="210"><template #default="{row}">
              <el-button type="primary" size="small" link @click="editUser(row)">编辑</el-button>
              <el-button type="warning" size="small" link @click="resetPassword(row)">重置密码</el-button>
              <el-button type="danger" size="small" link @click="deleteUser(row)">删除</el-button>
            </template></el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>

      <!-- 数据库迁移（仅管理员，WP/Discuz 风格向导） -->
      <el-tab-pane v-if="showServerOps" label="数据库迁移" name="database">
        <SettingsDatabaseMigration />
      </el-tab-pane>


      <!-- 数据库备份（仅管理员） -->
      <el-tab-pane v-if="showServerOps" label="数据库备份" name="backup">
        <SettingsDatabaseBackup />
      </el-tab-pane>


      <!-- 健康检查（仅管理员） -->
      <el-tab-pane v-if="showServerOps" label="健康检查" name="health">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>系统健康检查</span>
              <el-button :icon="Refresh" @click="fetchHealth" :loading="healthLoading">刷新</el-button>
            </div>
          </template>
          <div v-loading="healthLoading">
            <el-result v-if="health.status === 'DOWN'" icon="error" title="系统异常"
                       sub-title="数据库连接失败，请检查配置" />
            <el-row v-else :gutter="16">
              <el-col :span="12">
                <el-card shadow="never" class="health-card">
                  <template #header><span>🗄️ 数据库</span></template>
                  <el-descriptions :column="1" size="small">
                    <el-descriptions-item label="状态">
                      <el-tag :type="health.database?.status === 'UP' ? 'success' : 'danger'" size="small">
                        {{ health.database?.status || '—' }}
                      </el-tag>
                    </el-descriptions-item>
                    <el-descriptions-item label="类型">{{ health.database?.type || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="产品">{{ health.database?.product || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="表数量">{{ health.database?.tableCount ?? '—' }}</el-descriptions-item>
                  </el-descriptions>
                </el-card>
              </el-col>
              <el-col :span="12">
                <el-card shadow="never" class="health-card">
                  <template #header><span>💾 磁盘 / 内存</span></template>
                  <el-descriptions :column="1" size="small">
                    <el-descriptions-item label="磁盘可用">{{ health.disk?.freeLabel || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="磁盘总量">{{ health.disk?.totalLabel || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="内存已用">{{ health.memory?.usedLabel || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="内存上限">{{ health.memory?.maxLabel || '—' }}</el-descriptions-item>
                  </el-descriptions>
                </el-card>
              </el-col>
            </el-row>
            <el-row :gutter="16" style="margin-top:16px">
              <el-col :span="24">
                <el-card shadow="never" class="health-card">
                  <template #header><span>⚙️ 运行环境</span></template>
                  <el-descriptions :column="3" size="small">
                    <el-descriptions-item label="Java">{{ health.javaVersion || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="操作系统">{{ health.os || '—' }}</el-descriptions-item>
                    <el-descriptions-item label="检查时间">{{ health.time || '—' }}</el-descriptions-item>
                  </el-descriptions>
                </el-card>
              </el-col>
            </el-row>
          </div>
        </el-card>
      </el-tab-pane>

      <!-- 操作审计日志（仅超管，U16） -->
      <el-tab-pane v-if="showServerOps" label="操作审计" name="audit">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>操作审计日志</span>
              <div class="header-actions">
                <el-input v-model="auditActionFilter" placeholder="动作过滤（如 ARRANGE，留空为全部）" clearable
                          size="small" style="width:240px" @keyup.enter="fetchAuditLogs" @clear="fetchAuditLogs" />
                <el-select v-model="auditLimit" size="small" style="width:130px" @change="fetchAuditLogs">
                  <el-option v-for="n in [50,100,200,500]" :key="n" :label="`最近 ${n} 条`" :value="n" />
                </el-select>
                <el-button type="primary" plain @click="showLoginSecurity = true">登录安全日志</el-button>
                <el-button :icon="Download" @click="exportAuditCsv">导出 CSV</el-button>
                <el-button :icon="Refresh" @click="fetchAuditLogs" :loading="auditLoading">刷新</el-button>
              </div>
            </div>
          </template>
          <div v-loading="auditLoading">
            <el-alert v-if="!auditLoading && !auditRecords.length" type="info" :closable="false" title="暂无审计记录" />
            <el-table v-else :data="auditRecords" stripe size="small" border>
              <el-table-column prop="createdAt" label="时间" width="175" />
              <el-table-column prop="operator" label="操作人" width="120" />
              <el-table-column label="动作" width="150">
                <template #default="{row}">
                  <el-tag size="small" :type="auditActionTag(row.action)">{{ row.action || '—' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="targetType" label="对象类型" width="130" />
              <el-table-column prop="targetId" label="对象ID" width="100" align="center" />
              <el-table-column prop="detail" label="详情" min-width="260" show-overflow-tooltip />
            </el-table>
            <div v-if="auditRecords.length" style="margin-top:10px;color:#909399;font-size:12px">
              共返回 {{ auditRecords.length }} 条（查询上限 {{ auditLimit }}）
            </div>
          </div>
        </el-card>
      </el-tab-pane>

      <!-- 大语言模型助手（仅超管） -->
      <el-tab-pane v-if="showServerOps" label="AI 助手" name="llm">
        <SettingsLlmAssistant />
      </el-tab-pane>

    </el-tabs>

    <LoginSecurityDrawer v-model="showLoginSecurity" />

    <!-- User Dialog -->
    <el-dialog v-model="showUserDialog" :title="editingUser?'编辑用户':'新增用户'" width="500px">
      <el-form :model="userForm" label-width="100px">
        <el-form-item label="用户名" required>
          <el-input v-model="userForm.username" placeholder="请输入用户名" />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="userForm.realName" placeholder="请输入姓名" />
        </el-form-item>
        <el-form-item label="角色" required>
          <el-select v-model="userForm.role" style="width:100%">
            <el-option label="管理员" value="ADMIN" />
            <el-option label="体育老师" value="TEACHER" />
            <el-option label="班主任" value="CLASS_TEACHER" />
            <el-option label="学生" value="STUDENT" />
          </el-select>
        </el-form-item>
        <el-form-item label="密码" v-if="!editingUser">
          <el-input v-model="userForm.password" type="password" placeholder="默认123456" show-password />
        </el-form-item>
        <el-form-item label="电话">
          <el-input v-model="userForm.phone" placeholder="请输入电话" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showUserDialog=false">取消</el-button>
        <el-button type="primary" @click="saveUser">确定</el-button>
      </template>
    </el-dialog>

    <!-- Grade Dialog -->
    <el-dialog v-model="showGradeDialog" :title="editingGrade?'编辑年级':'新增年级'" width="420px">
      <el-form :model="gradeForm" label-width="100px">
        <el-form-item label="年级名称">
          <el-input v-model="gradeForm.name" placeholder="如：高一年级" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="gradeForm.sortOrder" :min="0" :max="99" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showGradeDialog=false">取消</el-button>
        <el-button type="primary" @click="saveGrade">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>
<script setup>
/**
 * 系统设置页：按页签装配自包含配置面板。
 * 积分规则、号码簿规则、编排规则、数据库迁移、数据库备份均已拆至 components/ 与 composables/settings/。
 */
import { ref, reactive, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { DocumentCopy, Plus, Delete, Refresh } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'
import { downloadApi } from '@/utils/download'
import { useAuthStore } from '@/stores/auth'
import { settingsTabVisible, initialSettingsTab } from '@/utils/settingsAccess'
import LoginSecurityDrawer from '@/components/security/LoginSecurityDrawer.vue'
import SettingsScoringRules from './components/SettingsScoringRules.vue'
import SettingsNumberRule from './components/SettingsNumberRule.vue'
import SettingsArrangeRules from './components/SettingsArrangeRules.vue'
import SettingsDatabaseMigration from './components/SettingsDatabaseMigration.vue'
import SettingsDatabaseBackup from './components/SettingsDatabaseBackup.vue'
import SettingsLlmAssistant from './components/SettingsLlmAssistant.vue'

const authStore = useAuthStore()
const route = useRoute()
const loading = ref(false)
const showBusiness = computed(() => settingsTabVisible('basic', route.path, authStore.userRole))
const showManage = computed(() => settingsTabVisible('batch', route.path, authStore.userRole))
const showServerOps = computed(() => settingsTabVisible('database', route.path, authStore.userRole))
const activeTab = ref(initialSettingsTab(route.path, authStore.userRole))
watch([() => route.path, () => authStore.userRole], () => {
  activeTab.value = initialSettingsTab(route.path, authStore.userRole)
})
watch(() => route.query.tab, tab => {
  if (tab && settingsTabVisible(String(tab), route.path, authStore.userRole)) activeTab.value = String(tab)
}, { immediate: true })
const showLoginSecurity = ref(false)
const isMobile = ref(window.innerWidth <= 768)

function checkMobile() { isMobile.value = window.innerWidth <= 768 }
onMounted(() => { window.addEventListener('resize', checkMobile) })
onBeforeUnmount(() => { window.removeEventListener('resize', checkMobile) })
const showUserDialog = ref(false)
const showGradeDialog = ref(false)
const editingUser = ref(null)
const editingGrade = ref(null)

const basicForm = reactive({ name:'', dateRange:[], location:'', organizer:'', status:'PREPARING' })
const appConfig = reactive({ port: 8080, bindMode: 'all', host: '' })
const currentPort = ref(window.location.port || '8080')










// ============ 健康检查 ============
const health = ref({})
const healthLoading = ref(false)

async function fetchHealth() {
  healthLoading.value = true
  try {
    const res = await request.get('/system/health-detail')
    health.value = res || {}
  } catch (e) { console.error(e) }
  finally { healthLoading.value = false }
}

// ============ 操作审计日志（U16） ============
const auditRecords = ref([])
const auditLoading = ref(false)
const auditActionFilter = ref('')
const auditLimit = ref(100)

async function fetchAuditLogs() {
  auditLoading.value = true
  try {
    const res = await request.get('/audit/logs', {
      params: { action: auditActionFilter.value || undefined, limit: auditLimit.value }
    })
    auditRecords.value = (res && Array.isArray(res.records)) ? res.records : (Array.isArray(res) ? res : [])
  } catch (e) {
    console.error(e)
    ElMessage.error('加载审计日志失败')
  } finally {
    auditLoading.value = false
  }
}

function auditActionTag(action) {
  if (!action) return 'info'
  if (action.includes('IMPORT') || action.includes('EXPORT')) return 'warning'
  if (action.includes('MODIFY') || action.includes('LOCK')) return 'danger'
  if (action.includes('ARRANGE')) return 'primary'
  return 'success'
}

function exportAuditCsv() {
  if (!auditRecords.value.length) { ElMessage.warning('暂无可导出的记录'); return }
  const header = ['时间', '操作人', '动作', '对象类型', '对象ID', '详情']
  const rows = auditRecords.value.map(r => [r.createdAt, r.operator, r.action, r.targetType, r.targetId, r.detail])
  const csv = [header, ...rows]
    .map(cols => cols.map(c => `"${String(c ?? '').replace(/"/g, '""')}"`).join(','))
    .join('\n')
  const blob = new Blob(['﻿' + csv], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `audit_logs_${Date.now()}.csv`
  a.click()
  URL.revokeObjectURL(url)
}

const gradeList = ref([])
const userList = ref([])
const userRoleTab = ref('ALL')
const classList = ref([])                 // 班级列表
const expandLoading = ref(null)           // 正在加载学生的班主任ID
const teacherStudentsCache = ref({})      // { teacherUserId: [students] }
const userRoleTabs = computed(()=>{
  const cats=[
    {key:'ALL',icon:'👥',label:'全部'},
    {key:'ADMIN',icon:'🛡️',label:'管理员'},
    {key:'TEACHER',icon:'🏅',label:'体育老师'},
    {key:'CLASS_TEACHER',icon:'📚',label:'班主任'},
    {key:'STUDENT',icon:'👨‍🎓',label:'学生'},
  ]
  cats.forEach(c=>{c.count=c.key==='ALL'?userList.value.length:userList.value.filter(u=>u.role===c.key).length})
  return cats
})
const filteredUsers = computed(()=>{
  if(userRoleTab.value==='ALL')return userList.value
  return userList.value.filter(u=>u.role===userRoleTab.value)
})
function onUserTabChange(tab){userRoleTab.value=tab}

// ============ 班主任 → 班级 → 学生 嵌套展开 ============
function getTeacherClass(teacherUser) {
  // 通过 teacherUserId 找到该班主任管辖的班级
  return classList.value.find(c => c.teacherUserId === teacherUser.id) || null
}
function getTeacherClassName(teacherUser) {
  const c = getTeacherClass(teacherUser)
  return c ? c.name : '未绑定班级'
}
function getTeacherStudents(teacherUser) {
  return teacherStudentsCache.value[teacherUser.id] || []
}
async function onTeacherExpand(row, expandedRows) {
  if (!expandedRows.includes(row)) return
  if (teacherStudentsCache.value[row.id]) return // 已缓存
  expandLoading.value = row.id
  try {
    const cls = getTeacherClass(row)
    if (!cls) { teacherStudentsCache.value[row.id] = []; return }
    const res = await request.get('/athletes', { params: { classId: cls.id, size: 200 } })
    teacherStudentsCache.value[row.id] = res.records || []
  } catch (e) { console.error(e); teacherStudentsCache.value[row.id] = [] }
  finally { expandLoading.value = null }
}

async function fetchClassList() {
  try {
    const res = await request.get('/classes', { params: { size: 500 } })
    classList.value = res.records || []
  } catch (e) { console.error(e) }
}

const userForm = reactive({ username:'', realName:'', role:'TEACHER', password:'', phone:'' })
const gradeForm = reactive({ name:'', sortOrder:0 })

const userImportUrl = apiBase() + '/system/users/import'

// 批量导入中心：四类名单导入入口（学生 / 班主任 / 体育老师 / 裁判）
const importEntries = [
  { key: 'students', name: '学生名单', desc: '批量导入学生花名册，自动生成运动员并分配号码簿（支持列映射预览）', action: '去导入学生名单', hash: '#/teacher/athletes' },
  { key: 'ct', name: '班主任名单', desc: '批量导入班主任账号（用户导入，角色选「班主任」）', action: '去导入用户', tab: 'users' },
  { key: 'pe', name: '体育老师', desc: '批量导入体育老师账号（用户导入，角色选「体育老师」）', action: '去导入用户', tab: 'users' },
  { key: 'ref', name: '裁判', desc: '批量导入裁判花名册（专长项目支持 [a,b，c] 逗号列表语法）', action: '去导入裁判', hash: '#/teacher/referees' }
]
const gotoImport = (row) => {
  if (row.hash) { window.location.hash = row.hash; return }
  if (row.tab) { activeTab.value = row.tab }
}
const uploadHeaders = { 'X-Requested-With': 'XMLHttpRequest' }
// ============ 批量创建 ============
const allGrades = ['高一','高二','高三','初一','初二','初三','一年级','二年级','三年级','四年级','五年级','六年级']
const gradeGroups = [
  { label:'🏫 高中', grades:['高一','高二','高三'] },
  { label:'🏫 初中', grades:['初一','初二','初三'] },
  { label:'🏫 小学', grades:['一年级','二年级','三年级','四年级','五年级','六年级'] }
]
const gradeActiveNames = ref(['高中'])  // 默认展开高中
const batchClass = reactive({ grades:['高一','高二','高三'], from:1, to:8, defaultPwd:'123456', loading:false })
function selectGroup(grp) { grp.grades.forEach(g => { if (!batchClass.grades.includes(g)) batchClass.grades.push(g) }) }
function deselectGroup(grp) { batchClass.grades = batchClass.grades.filter(g => !grp.grades.includes(g)) }
const batchUser = reactive({ role:'TEACHER', count:10, prefix:'', password:'123456', loading:false })

async function doBatchCreateClass() {
  if (batchClass.grades.length === 0) { ElMessage.warning('请选择年级'); return }
  batchClass.loading = true
  try {
    const res = await request.post('/classes/batch', {
      grades: batchClass.grades,
      classFrom: batchClass.from,
      classTo: batchClass.to,
      defaultPwd: batchClass.defaultPwd || '123456'
    })
    ElMessage.success(`班级 ${res.createdClasses} 个 + 班主任 ${res.createdTeachers} 个，跳过 ${res.skipped} 个`)
  } catch(e) { console.error(e) } finally { batchClass.loading = false }
}

async function doBatchCreateUser() {
  if (!batchUser.prefix) { ElMessage.warning('请输入用户名前缀'); return }
  batchUser.loading = true
  try {
    const users = []
    for (let i = 1; i <= batchUser.count; i++) {
      users.push({
        username: batchUser.prefix + String(i).padStart(2, '0'),
        realName: batchUser.prefix + String(i).padStart(2, '0'),
        role: batchUser.role,
        password: batchUser.password || '123456'
      })
    }
    const res = await request.post('/system/users/batch', { users })
    ElMessage.success(`用户批量创建完成：新增 ${res.created} 个，跳过 ${res.skipped} 个`)
    fetchUserList()
  } catch(e) { console.error(e) } finally { batchUser.loading = false }
}

function roleLabel(role) {
  const m = { ADMIN:'管理员', TEACHER:'体育老师', CLASS_TEACHER:'班主任', STUDENT:'学生' }
  return m[role] || role
}

// ---- fetch ----
async function fetchSettings() {
  loading.value = true
  try {
    const res = await request.get('/system/config')
    if (res) {
      if (res.name) basicForm.name = res.name
      if (res.location) basicForm.location = res.location
      if (res.organizer) basicForm.organizer = res.organizer
      if (res.status) basicForm.status = res.status
      if (res.scoringRules) Object.assign(scoringForm, res.scoringRules)
      if (res.recordBonus!==undefined) recordBonus.value = res.recordBonus
      if (res.participationPoints!==undefined) participationPoints.value = res.participationPoints
      if (res.maxEventsPerAthlete!==undefined) maxEventsPerAthlete.value = parseInt(res.maxEventsPerAthlete)||3
      if (res.maxAthletesPerEvent!==undefined) maxAthletesPerEvent.value = parseInt(res.maxAthletesPerEvent)||3
    }
  } catch(e) { console.error(e) }
  finally { loading.value = false }
}

async function fetchGradeList() {
  try {
    const res = await request.get('/system/grades')
    gradeList.value = Array.isArray(res) ? res : []
  } catch(e) { console.error(e) }
}

async function fetchUserList() {
  try {
    const res = await request.get('/system/users')
    userList.value = Array.isArray(res) ? res : (res?.records || [])
  } catch(e) { console.error(e) }
}

// ---- save basic / scoring ----
async function saveBasic() {
  loading.value = true
  try {
    await request.put('/system/config/basic', basicForm)
    ElMessage.success('基本设置保存成功')
  } catch(e) { console.error(e) }
  finally { loading.value = false }
}

// ---- 应用运行配置（服务端口 + 网络绑定） ----
const previewAccessUrl = computed(() => {
  const mode = appConfig.bindMode
  let hostPart = window.location.hostname || 'localhost'
  if (mode === 'localhost') hostPart = '127.0.0.1'
  else if (mode === 'ipv6') hostPart = '[::]'
  else if (mode === 'ip') hostPart = appConfig.host || '指定IP'
  return `http://${hostPart}:${appConfig.port}`
})
async function fetchAppConfig() {
  try {
    const res = await request.get('/system/app-config')
    if (res) {
      if (res.port) appConfig.port = Number(res.port) || 8080
      if (res.bindMode) appConfig.bindMode = res.bindMode
      if (res.host != null) appConfig.host = res.host
    }
  } catch (e) { console.error(e) }
}
async function saveAppConfig() {
  loading.value = true
  try {
    await request.put('/system/app-config', {
      port: appConfig.port,
      bindMode: appConfig.bindMode,
      host: appConfig.host
    })
    ElMessage.success('运行配置已保存，重启应用后生效')
  } catch (e) { console.error(e) }
  finally { loading.value = false }
}







// ---- grades ----
function openAddGrade() {
  editingGrade.value = null
  gradeForm.name = ''
  gradeForm.sortOrder = gradeList.value.length + 1
  showGradeDialog.value = true
}
function openEditGrade(row) {
  editingGrade.value = row
  gradeForm.name = row.name
  gradeForm.sortOrder = row.sortOrder
  showGradeDialog.value = true
}
async function saveGrade() {
  try {
    if (editingGrade.value) {
      await request.put('/system/grades/' + editingGrade.value.id, { name:gradeForm.name, sortOrder:gradeForm.sortOrder })
      ElMessage.success('年级更新成功')
    } else {
      await request.post('/system/grades', { name:gradeForm.name, sortOrder:gradeForm.sortOrder })
      ElMessage.success('年级添加成功')
    }
    showGradeDialog.value = false
    fetchGradeList()
  } catch(e) { console.error(e) }
}
async function deleteGradeItem(row) {
  try {
    await ElMessageBox.confirm('确定删除「'+row.name+'」吗？', '提示', { type:'warning' })
    await request.delete('/system/grades/' + row.id)
    ElMessage.success('删除成功')
    fetchGradeList()
  } catch(e) { if(e!=='cancel') console.error(e) }
}

// ---- users ----
function openAddUser() {
  editingUser.value = null
  Object.assign(userForm, { username:'', realName:'', role:'TEACHER', password:'', phone:'' })
  showUserDialog.value = true
}
function editUser(row) {
  editingUser.value = row
  Object.assign(userForm, { username:row.username, realName:row.realName||'', role:row.role, phone:row.phone||'', password:'' })
  showUserDialog.value = true
}
async function saveUser() {
  try {
    if (editingUser.value) {
      await request.put('/system/users/' + editingUser.value.id, { username:userForm.username, realName:userForm.realName, role:userForm.role, phone:userForm.phone })
      ElMessage.success('用户更新成功')
    } else {
      await request.post('/system/users', { username:userForm.username, realName:userForm.realName, role:userForm.role, password:userForm.password||'123456', phone:userForm.phone })
      ElMessage.success('用户创建成功')
    }
    showUserDialog.value = false
    editingUser.value = null
    fetchUserList()
  } catch(e) { console.error(e) }
}
async function deleteUser(row) {
  try {
    await ElMessageBox.confirm('确定删除用户「'+row.username+'」吗？', '提示', { type:'warning' })
    await request.delete('/system/users/' + row.id)
    ElMessage.success('删除成功')
    fetchUserList()
  } catch(e) { if(e!=='cancel') console.error(e) }
}
async function resetPassword(row) {
  try {
    await ElMessageBox.confirm('确定重置「'+row.username+'」的密码为 123456 吗？', '提示', { type:'warning' })
    await request.put('/system/users/' + row.id + '/reset-password')
    ElMessage.success('密码已重置为 123456')
  } catch(e) { if(e!=='cancel') console.error(e) }
}
function onUserImportSuccess(res) {
  if (res && res.code === 200) {
    const d = res.data
    ElMessage.success('导入完成：成功 ' + (d.success || 0) + ' 条，失败 ' + (d.failed || 0) + ' 条')
    fetchUserList()
  }
}
function onUserImportError() {
  ElMessage.error('导入失败，请检查文件格式')
}
function downloadUserTemplate() {
  window.open(apiBase() + '/system/users/template', '_blank')
}

onMounted(() => {
  if (showBusiness.value) {
    fetchSettings()
    fetchGradeList()
    fetchClassList()
    fetchAppConfig()
  }
  if (showManage.value) fetchUserList()
  if (showServerOps.value) {
    fetchHealth()
    fetchAuditLogs()
  }
})


</script>
<style scoped>
.settings-page { min-height:100%; }
.settings-page :deep(.el-tabs) { min-height:100%; }
.settings-page :deep(.el-tabs__content) { padding-left:20px; overflow:visible; }
.settings-page :deep(.el-tabs__header) { margin-right:8px; }
.card-header { display:flex; justify-content:space-between; align-items:center; }
.header-actions { display:flex; align-items:center; flex-wrap:wrap; gap:4px; }
@media(max-width:768px) {
  .settings-page { height:auto; overflow:visible; }
  .settings-page :deep(.el-tabs) { height:auto; }
  .settings-page :deep(.el-tabs__content) { padding-left:0; padding-top:12px; height:auto; overflow:visible; }
  .settings-page :deep(.el-tabs__header) { margin-right:0; margin-bottom:8px; }
}
</style>

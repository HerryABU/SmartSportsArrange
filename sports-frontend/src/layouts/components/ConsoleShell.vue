<template>
  <div class="console-layout role-root" :style="{ '--nav-active': accent }">
    <div class="sidebar">
      <div class="sidebar-header">
        <div class="logo"><span class="logo-icon">{{ icon }}</span><span class="logo-text">{{ brand }}</span></div>
        <div class="role-badge"><el-tag size="small" :type="badgeType" effect="dark" round>{{ roleLabel }}</el-tag></div>
      </div>
      <el-menu :default-active="activeMenu" router class="sidebar-menu">
        <template v-for="(group, gi) in navGroups" :key="gi">
          <el-menu-item-group v-if="group.title" :title="group.title">
            <el-menu-item v-for="item in group.items" :key="item.path" :index="item.path">
              <el-icon v-if="item.iconComp"><component :is="item.iconComp" /></el-icon>
              <span v-else class="emoji-ico">{{ item.icon }}</span>
              <span>{{ item.label }}</span>
            </el-menu-item>
          </el-menu-item-group>
          <el-menu-item v-else v-for="item in group.items" :key="item.path" :index="item.path">
            <el-icon v-if="item.iconComp"><component :is="item.iconComp" /></el-icon>
            <span v-else class="emoji-ico">{{ item.icon }}</span>
            <span>{{ item.label }}</span>
          </el-menu-item>
        </template>
      </el-menu>
    </div>

    <el-drawer v-model="drawerVisible" direction="ltr" :show-close="false" size="240px" class="mobile-sidebar-drawer"
               :style="{ '--nav-active': accent }">
      <template #header>
        <div class="logo"><span class="logo-icon">{{ icon }}</span><span class="logo-text">{{ brand }}</span></div>
      </template>
      <el-menu :default-active="activeMenu" router class="sidebar-menu" @select="drawerVisible = false">
        <template v-for="(group, gi) in navGroups" :key="gi">
          <el-menu-item-group v-if="group.title" :title="group.title">
            <el-menu-item v-for="item in group.items" :key="item.path" :index="item.path">
              <el-icon v-if="item.iconComp"><component :is="item.iconComp" /></el-icon>
              <span v-else class="emoji-ico">{{ item.icon }}</span>
              <span>{{ item.label }}</span>
            </el-menu-item>
          </el-menu-item-group>
          <el-menu-item v-else v-for="item in group.items" :key="item.path" :index="item.path">
            <el-icon v-if="item.iconComp"><component :is="item.iconComp" /></el-icon>
            <span v-else class="emoji-ico">{{ item.icon }}</span>
            <span>{{ item.label }}</span>
          </el-menu-item>
        </template>
      </el-menu>
    </el-drawer>

    <div class="main-container">
      <div class="header">
        <div class="header-left">
          <el-button class="mobile-menu-btn" :icon="Expand" size="small" text @click="drawerVisible = true" />
          <el-breadcrumb>
            <el-breadcrumb-item>{{ brand }}</el-breadcrumb-item>
            <el-breadcrumb-item v-if="title">{{ title }}</el-breadcrumb-item>
          </el-breadcrumb>
        </div>
        <div class="header-right">
          <el-tooltip v-if="showMeetPill" :content="hasActiveMeet ? '点击设置 / 切换当前届' : '尚未设置运动会，请先创建并设为当前届'" placement="bottom">
            <el-tag v-if="hasActiveMeet" class="meet-pill" type="warning" effect="light" @click="goMeets">
              <el-icon><Collection /></el-icon><span>当前届：{{ meetName }}</span>
            </el-tag>
            <el-tag v-else class="meet-pill" type="danger" effect="dark" @click="goMeets">未设置运动会</el-tag>
          </el-tooltip>
          <el-button :icon="isDark ? 'Sunny' : 'Moon'" circle size="small" @click="toggleDark" class="theme-toggle" />
          <NotificationBell />
          <el-dropdown trigger="click" @command="handleCmd">
            <div class="user-trigger">
              <el-avatar :size="30" icon="UserFilled" />
              <span class="uname">{{ authStore.user?.realName || authStore.user?.username }}</span>
              <el-icon><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="security"><el-icon><Lock /></el-icon>登录安全</el-dropdown-item>
                <el-dropdown-item command="pwd"><el-icon><Lock /></el-icon>修改密码</el-dropdown-item>
                <el-dropdown-item divided command="logout"><el-icon><SwitchButton /></el-icon>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
      <div class="content">
        <router-view v-slot="{ Component }">
          <transition name="page-fade" mode="out-in"><component :is="Component" /></transition>
        </router-view>
      </div>
      <AppFooter />
    </div>

    <el-dialog v-model="showPwd" title="修改密码" width="380px" :close-on-click-modal="false">
      <el-form :model="pf" label-width="80px">
        <el-form-item label="旧密码"><el-input v-model="pf.old" type="password" show-password placeholder="请输入旧密码" /></el-form-item>
        <el-form-item label="新密码"><el-input v-model="pf.new1" type="password" show-password placeholder="请输入新密码" /></el-form-item>
        <el-form-item label="确认密码"><el-input v-model="pf.new2" type="password" show-password placeholder="请再次输入新密码" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="showPwd=false">取消</el-button><el-button type="primary" @click="doPwd" :loading="pwdLoading">确认</el-button></template>
    </el-dialog>
    <LoginSecurityDrawer v-model="showLoginSecurity" />
  </div>
</template>

<script setup>
import { ref, computed, reactive, watch, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Expand, Collection, Lock, SwitchButton, ArrowDown } from '@element-plus/icons-vue'
import request from '@/utils/request'
import NotificationBell from '@/components/common/NotificationBell.vue'
import AppFooter from '@/components/common/AppFooter.vue'
import LoginSecurityDrawer from '@/components/security/LoginSecurityDrawer.vue'

const props = defineProps({
  brand: { type: String, required: true },
  icon: { type: String, default: '🏢' },
  roleLabel: { type: String, required: true },
  badgeType: { type: String, default: 'danger' },
  accent: { type: String, default: 'linear-gradient(135deg,#1d4ed8,#4338ca)' },
  navGroups: { type: Array, required: true },
  showMeetPill: { type: Boolean, default: false }
})

const route = useRoute(); const router = useRouter()
const authStore = useAuthStore(); const appStore = useAppStore()
const activeMenu = ref('')
const title = computed(() => route.meta?.title || '')
const isDark = ref(document.documentElement.classList.contains('dark'))
const drawerVisible = ref(false)
const showPwd = ref(false); const pwdLoading = ref(false)
const showLoginSecurity = ref(false)
const pf = reactive({ old: '', new1: '', new2: '' })
const meetName = computed(() => appStore.meetName)
const hasActiveMeet = computed(() => !!appStore.currentMeet)
function goMeets () { router.push('/unit/meets') }

function toggleDark () {
  isDark.value = !isDark.value
  document.documentElement.classList.toggle('dark', isDark.value)
  localStorage.setItem('theme', isDark.value ? 'dark' : 'light')
}
function handleCmd (cmd) {
  if (cmd === 'logout') {
    ElMessageBox.confirm('确定退出？', '提示', { type: 'warning' })
      .then(() => { authStore.logout(); router.push('/login') }).catch(() => {})
  } else if (cmd === 'pwd') { pf.old = ''; pf.new1 = ''; pf.new2 = ''; showPwd.value = true }
  else if (cmd === 'security') { showLoginSecurity.value = true }
}
async function doPwd () {
  if (!pf.old || !pf.new1) return ElMessage.warning('请填写密码')
  if (pf.new1 !== pf.new2) return ElMessage.warning('两次密码不一致')
  pwdLoading.value = true
  try {
    await request.post('/auth/change-password', { oldPassword: pf.old, newPassword: pf.new1 })
    ElMessage.success('密码修改成功'); showPwd.value = false
  } catch (e) {} finally { pwdLoading.value = false }
}
watch(() => route.fullPath, p => { activeMenu.value = p }, { immediate: true })
onMounted(() => { if (props.showMeetPill) appStore.fetchCurrentMeet().catch(() => {}) })
</script>

<style scoped>
.console-layout { display: flex; height: 100vh; height: 100dvh; overflow: hidden; background: var(--bg-page); }
.sidebar { width: 228px; flex-shrink: 0; background: var(--bg-sidebar); display: flex; flex-direction: column;
  box-shadow: var(--nav-shadow); border-right: 1px solid var(--nav-border); z-index: 10; }
.sidebar-header { padding: 16px; border-bottom: 1px solid var(--nav-border); }
.logo { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
.logo-icon { font-size: 24px; }
.logo-text { color: var(--nav-text-strong); font-size: 16px; font-weight: 700; letter-spacing: .5px; }
.role-badge { margin-left: 34px; }
.role-badge :deep(.el-tag--danger) { --el-tag-bg-color: #b91c1c; --el-tag-border-color: #b91c1c; }
.role-badge :deep(.el-tag--primary) { --el-tag-bg-color: #1d4ed8; --el-tag-border-color: #1d4ed8; }
.role-badge :deep(.el-tag--success) { --el-tag-bg-color: #0f766e; --el-tag-border-color: #0f766e; }
.role-badge :deep(.el-tag--warning) { --el-tag-bg-color: #b45309; --el-tag-border-color: #b45309; }
.sidebar-menu { border-right: none; background: transparent !important; flex: 1; padding-top: 4px; overflow-y: auto; }
.sidebar-menu :deep(.el-menu-item-group__title) { color: var(--nav-group); font-size: 11px; padding: 12px 16px 4px; letter-spacing: .5px; }
.sidebar-menu :deep(.el-menu-item) { color: var(--nav-text) !important; margin: 2px 8px; border-radius: 10px;
  height: 42px; line-height: 42px; font-size: 13px; transition: all .2s; }
.sidebar-menu :deep(.el-menu-item:hover) { background: var(--nav-hover-bg) !important; color: var(--nav-text-hover) !important; }
.sidebar-menu :deep(.el-menu-item.is-active) { background: var(--nav-active) !important; color: #fff !important;
  box-shadow: 0 4px 12px rgba(59,130,246,.3); }
.emoji-ico { font-size: 16px; margin-right: 6px; }
.main-container { flex: 1; display: flex; flex-direction: column; overflow: hidden; }
.header { height: 52px; display: flex; align-items: center; justify-content: space-between; padding: 0 20px;
  background: var(--bg-header); backdrop-filter: blur(12px); border-bottom: 1px solid var(--border-light); flex-shrink: 0; }
.header-left { display: flex; align-items: center; gap: 8px; min-width: 0; }
.header-right { display: flex; align-items: center; gap: 8px; flex: 0 0 auto; }
.meet-pill { cursor: pointer; font-weight: 600; }
.theme-toggle { border: 1px solid var(--border-light); background: var(--bg-card); }
.user-trigger { display: flex; align-items: center; gap: 8px; cursor: pointer; padding: 4px 10px; border-radius: 10px; }
.user-trigger:hover { background: rgba(0,0,0,.04); }
.uname { font-size: 13px; color: var(--text-primary); font-weight: 500; }
.content { flex: 1; overflow-y: auto; padding: 20px; background: var(--bg-page); }
.page-fade-enter-active { animation: fadeIn .3s ease; }
.page-fade-leave-active { animation: fadeIn .2s ease reverse; }
@keyframes fadeIn { from { opacity: 0; transform: translateY(6px); } to { opacity: 1; transform: translateY(0); } }
.mobile-menu-btn { display: none; }
@media (max-width: 768px) {
  .sidebar { display: none !important; }
  .mobile-menu-btn { display: inline-flex !important; }
  .header { padding: 0 10px !important; gap: 6px; }
  .header-left { flex: 1 1 auto; overflow: hidden; }
  .header-left :deep(.el-breadcrumb) { min-width: 0; overflow: hidden; }
  .header-left :deep(.el-breadcrumb__item:last-child) { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .uname { display: none; }
  .meet-pill :deep(span) { display: none; }
  .content { padding: 12px !important; }
}
</style>

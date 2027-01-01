<template>
  <div class="referee-layout role-root role-referee">
    <div class="sidebar">
      <div class="sidebar-header">
        <div class="logo"><span class="logo-icon">🧑‍⚖️</span><span class="logo-text">裁判工作台</span></div>
        <div class="role-badge">
          <span class="role-chip">🥇 裁判视角</span>
        </div>
      </div>
      <el-menu :default-active="activeMenu" router class="sidebar-menu">
        <el-menu-item index="/referee/dashboard"><el-icon><HomeFilled /></el-icon><span>我的执裁安排</span></el-menu-item>
        <el-menu-item v-if="!isReferee" index="/referee/board"><el-icon><Medal /></el-icon><span>全体裁判安排</span></el-menu-item>
        <el-menu-item index="/teacher/help"><el-icon><Reading /></el-icon><span>说明书</span></el-menu-item>
      </el-menu>
      <div class="sidebar-foot">
        <el-button v-if="!isReferee" class="foot-btn" @click="backToConsole">← 返回主控端</el-button>
        <el-button v-else class="foot-btn" @click="logout">退出登录</el-button>
      </div>
    </div>

    <!-- Mobile drawer：手机上侧栏隐藏，必须有入口，否则无法导航 -->
    <el-drawer v-model="drawerVisible" direction="ltr" :show-close="false" size="220px" class="mobile-sidebar-drawer"
      :style="{ '--nav-active': 'linear-gradient(135deg,#b45309,#92400e)' }">
      <template #header>
        <div class="logo"><span class="logo-icon">🧑‍⚖️</span><span class="logo-text">裁判工作台</span></div>
      </template>
      <el-menu :default-active="activeMenu" router class="sidebar-menu" @select="drawerVisible = false">
        <el-menu-item index="/referee/dashboard"><el-icon><HomeFilled /></el-icon><span>我的执裁安排</span></el-menu-item>
        <el-menu-item v-if="!isReferee" index="/referee/board"><el-icon><Medal /></el-icon><span>全体裁判安排</span></el-menu-item>
        <el-menu-item index="/teacher/help"><el-icon><Reading /></el-icon><span>说明书</span></el-menu-item>
      </el-menu>
      <div class="sidebar-foot">
        <el-button v-if="!isReferee" class="foot-btn" @click="backToConsole">← 返回主控端</el-button>
        <el-button v-else class="foot-btn" @click="logout">退出登录</el-button>
      </div>
    </el-drawer>

    <div class="main">
      <div class="header">
        <div class="header-left">
          <el-button class="mobile-menu-btn" :icon="Expand" size="small" text @click="drawerVisible = true" />
          <span class="page-title">{{ route.meta?.title || '裁判工作台' }}</span>
        </div>
        <div class="header-right">
          <NotificationBell />
          <el-button size="small" text @click="showLoginSecurity = true">登录安全</el-button>
          <span class="who">{{ authStore.user?.realName || authStore.user?.username || '' }}</span>
        </div>
      </div>
      <div class="content">
        <router-view v-slot="{ Component }">
          <transition name="page-fade" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </div>
      <AppFooter />
    </div>
    <LoginSecurityDrawer v-model="showLoginSecurity" />
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { HomeFilled, Medal, Reading, Expand } from '@element-plus/icons-vue'
import NotificationBell from '@/components/common/NotificationBell.vue'
import AppFooter from '@/components/common/AppFooter.vue'
import LoginSecurityDrawer from '@/components/security/LoginSecurityDrawer.vue'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const showLoginSecurity = ref(false)
const drawerVisible = ref(false)

const activeMenu = computed(() => route.path)
const isReferee = computed(() => !!authStore.isReferee)

function backToConsole() {
  if (authStore.isClassTeacher) router.push('/class-teacher/dashboard')
  else if (authStore.isStudent) router.push('/student/home')
  else router.push('/teacher/dashboard')
}

function logout() {
  authStore.logout()
  router.push('/login')
}
</script>

<style scoped>
.referee-layout { display: flex; height: 100vh; height: 100dvh; overflow: hidden; }

.sidebar {
  width: 220px; flex-shrink: 0;
  --nav-active: linear-gradient(135deg, #b45309, #92400e);
  background: var(--bg-sidebar);
  display: flex; flex-direction: column;
  box-shadow: var(--nav-shadow); border-right: 1px solid var(--nav-border); z-index: 10;
}
.sidebar-header { padding: 16px; border-bottom: 1px solid var(--nav-border); }
.logo { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
.logo-icon { font-size: 24px; }
.logo-text { color: var(--nav-text-strong); font-size: 16px; font-weight: 700; letter-spacing: .5px; }
.role-badge { margin-left: 34px; }

.sidebar-menu { border-right: none; background: transparent !important; flex: 1; padding-top: 4px; overflow-y: auto; }
.sidebar-menu :deep(.el-menu-item) {
  color: var(--nav-text) !important;
  margin: 2px 8px; border-radius: 10px; height: 42px; line-height: 42px;
  font-size: 13px; transition: all .2s;
}
.sidebar-menu :deep(.el-menu-item:hover) { background: var(--nav-hover-bg) !important; color: var(--nav-text-hover) !important; }
.sidebar-menu :deep(.el-menu-item.is-active) {
  background: var(--nav-active, linear-gradient(135deg, #b45309, #92400e)) !important;
  color: #fff !important; box-shadow: 0 4px 12px rgba(245, 158, 11, .3);
}

.sidebar-foot { padding: 12px 16px 16px; }
.foot-btn {
  width: 100%; justify-content: flex-start;
  color: var(--nav-text) !important;
  background: var(--nav-foot-bg) !important;
  border: 1px solid var(--nav-foot-border) !important; font-size: 13px;
}
.foot-btn:hover { background: rgba(255, 255, 255, .18) !important; color: #fff !important; }

.main { flex: 1; display: flex; flex-direction: column; overflow: hidden; background: var(--bg-subtle); }
.header {
  height: 56px; flex-shrink: 0; background: var(--bg-elevated); border-bottom: 1px solid var(--border-light);
  display: flex; align-items: center; justify-content: space-between; padding: 0 20px;
}
.page-title { font-size: 16px; font-weight: 700; color: var(--text-primary); }
.header-right { display: flex; align-items: center; gap: 10px; }
.who { font-size: 13px; color: var(--text-muted); }

.content { flex: 1; overflow-y: auto; padding: 20px; }

.page-fade-enter-active, .page-fade-leave-active { transition: opacity .18s ease, transform .18s ease; }
.page-fade-enter-from { opacity: 0; transform: translateY(6px); }
.page-fade-leave-to { opacity: 0; transform: translateY(-6px); }

.mobile-menu-btn { display: none; }
.header-left { display: flex; align-items: center; gap: 8px; min-width: 0; }

@media (max-width: 768px) {
  .sidebar { display: none; }
  .mobile-menu-btn { display: inline-flex; }
  .content { padding: 12px; }
  .header { padding: 0 10px; gap: 6px; }
  .header-left { flex: 1 1 auto; overflow: hidden; }
  .page-title { font-size: 15px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .header-right { flex: 0 0 auto; gap: 6px; }
  .who { display: none; }
}
</style>

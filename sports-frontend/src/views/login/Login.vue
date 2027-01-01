<template>
  <div class="login-root">
    <!-- ===== Left Panel（品牌展示，无动画角色） ===== -->
    <div class="leftPanel" :style="{ background: theme.gradient }">
      <div class="leftTop">
        <div class="brandMark">
          <svg width="28" height="28" viewBox="0 0 28 28" fill="none">
            <rect width="28" height="28" rx="7" fill="white" fill-opacity="0.15"/>
            <path d="M7 14L12 9L17 14L12 19L7 14Z" fill="white" fill-opacity="0.9"/>
            <path d="M13 14L18 9L21 12V16L18 19L13 14Z" fill="white" fill-opacity="0.5"/>
          </svg>
        </div>
        <span class="brandName">{{ theme.brand }}</span>
      </div>

      <div class="leftBody">
        <h2 class="heroTitle">{{ theme.heroTitle }}</h2>
        <p class="heroSub">{{ theme.heroSub }}</p>
        <ul class="featureList">
          <li v-for="f in theme.features" :key="f"><span class="dot"></span>{{ f }}</li>
        </ul>
      </div>

      <div class="decorBlur1"></div>
      <div class="decorBlur2"></div>
      <div class="decorGrid"></div>
    </div>

    <!-- ===== Right Panel（登录表单） ===== -->
    <div class="rightPanel">
      <div class="formWrapper" :class="{ shaking: shaking }">
        <p class="panelTag">WELCOME</p>
        <div class="mobileLogo">
          <div class="mobileLogoIcon">
            <svg width="20" height="20" viewBox="0 0 28 28" fill="none">
              <rect width="28" height="28" rx="7" fill="#1e40af" fill-opacity="0.15"/>
            </svg>
          </div>
          <span>{{ theme.brand }}</span>
        </div>

        <div class="formHeader">
          <h1 class="formTitle">{{ theme.formTitle }}</h1>
          <p class="formSubtitle">{{ theme.formSubtitle }}</p>
        </div>

        <!-- SaaS 四类身份入口（仅服务器级部署开启 saas.enabled 时显示） -->
        <SaasEntryTabs v-if="saasEnabled" v-model="saasEntry" />

        <!-- Role selector（单机构原版入口） -->
        <div v-if="!saasEnabled" class="roleRow">
          <div v-for="r in roles" :key="r.key"
               class="roleItem" :class="{on:activeRole===r.key}"
               @click="activeRole=r.key">
            <span class="ri">{{r.icon}}</span>
            <span class="rl">{{r.label}}</span>
          </div>
        </div>

        <form id="loginForm" autocomplete="off" @submit.prevent="handleLogin">
          <div v-if="saasEnabled && saasEntry==='MEMBER'" class="inputGroup">
            <div class="fieldLabel">区组织代码 <span class="optional">（无上级可空选）</span></div>
            <div class="inputWrapper">
              <input type="text" v-model="loginForm.regionCode" placeholder="先输入区组织代码，没有可留空" autocomplete="off">
            </div>
          </div>

          <div v-if="saasEnabled && saasEntry==='MEMBER'" class="inputGroup">
            <div class="fieldLabel">单位代码</div>
            <div class="inputWrapper">
              <input type="text" v-model="loginForm.unitCode" placeholder="再输入自己单位的代码" autocomplete="off">
            </div>
            <div class="fieldError" v-if="unitCodeError">{{ unitCodeError }}</div>
          </div>

          <div v-if="saasEnabled && (saasEntry==='REGION' || saasEntry==='UNIT_ADMIN')" class="inputGroup">
            <div class="fieldLabel">上级组织 ID
              <span class="optional">{{ saasEntry==='REGION' ? '（地区管理员必填，即服务器组织 ID）' : '（有上级地区时必填）' }}</span>
            </div>
            <div class="inputWrapper">
              <input type="text" v-model="loginForm.parentId"
                     :placeholder="saasEntry==='REGION' ? '请填写服务器组织 ID' : '仅自己可留空；有上级请填上级组织 ID'"
                     autocomplete="off">
            </div>
            <div class="fieldError" v-if="parentIdError">{{ parentIdError }}</div>
          </div>

          <div class="inputGroup">
            <div class="fieldLabel">用户名</div>
            <div class="inputWrapper">
              <span class="prefixIcon">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/><circle cx="12" cy="7" r="4"/></svg>
              </span>
              <input type="text" id="username" v-model="loginForm.username" placeholder="请输入用户名" autocomplete="off">
            </div>
            <div class="fieldError" v-if="usernameError">{{ usernameError }}</div>
          </div>

          <div class="inputGroup">
            <div class="fieldLabel">密码</div>
            <div class="inputWrapper">
              <span class="prefixIcon">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="11" width="18" height="11" rx="2" ry="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>
              </span>
              <input :type="showPassword ? 'text' : 'password'" v-model="loginForm.password" placeholder="请输入密码" autocomplete="off">
              <button type="button" class="eyeToggle" tabindex="-1" @click="showPassword = !showPassword">
                <svg v-if="!showPassword" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94"/><path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19"/><path d="M14.12 14.12a3 3 0 1 1-4.24-4.24"/><line x1="1" y1="1" x2="23" y2="23"/></svg>
                <svg v-else width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>
              </button>
            </div>
            <div class="fieldError" v-if="passwordError">{{ passwordError }}</div>
          </div>

          <div class="errorBox" v-if="errorMsg">{{ errorMsg }}</div>

          <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:18px;">
            <label style="display:flex;align-items:center;gap:6px;font-size:13px;color:#64748b;cursor:pointer;user-select:none;">
              <input type="checkbox" v-model="rememberMe" style="accent-color:#0f766e;width:14px;height:14px;">
              记住我
            </label>
          </div>

          <button type="submit" class="submitBtn" :disabled="loading">
            <span v-if="loading" class="spin"></span>{{loading?'安全验证中...':btnText}}
          </button>
        </form>

        <p class="footerHint">
          <span @click="showForgot=true" style="cursor:pointer">忘记密码？</span> |
          <span @click="showHelp=true" style="cursor:pointer">使用帮助</span> |
          默认账号 {{ theme.defaultAccount }}
        </p>
        <p class="versionLine">SmartSportsArrange v{{ appVersion }}</p>
      </div>
    </div>

    <!-- Dialogs -->
    <el-dialog v-model="showForgot" title="忘记密码" width="420px">
      <el-alert type="info" :closable="false" show-icon>
        <template #title>
          <p v-if="saasEnabled">服务器管理员 super → 地区管理员 root → 单位管理员 / 单位成员 admin</p>
          <p v-else>👨‍🎓 学生→班主任 | 👨‍🏫 教师→管理员 | 🛡️ 管理员→其他管理员</p>
        </template>
      </el-alert>
    </el-dialog>
    <el-dialog v-model="showHelp" title="使用帮助" width="420px">
      <el-alert type="success" :closable="false" show-icon>
        <template #title>
          <p v-if="saasEnabled">🖥️服务器管理员 🌍地区管理员 🏫单位管理员 👨‍🏫单位成员（老师/个人）</p>
          <p v-else>🛡️管理员 🏅体育老师 📚班主任 👨‍🎓学生</p>
        </template>
      </el-alert>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import request from '@/utils/request'
import pkg from '../../../package.json'
import { fetchAppVersion } from '@/utils/appVersion'
import SaasEntryTabs from './components/SaasEntryTabs.vue'

/** 版本号与 AppFooter 同源：先内联版本，随后由后端运行版本覆盖 */
const appVersion = ref(pkg.version)
fetchAppVersion().then(v => { appVersion.value = v })

const router = useRouter()
const authStore = useAuthStore()

const activeRole = ref('TEACHER')
const saasEnabled = ref(false)
const saasEntry = ref('SERVER')
const loading = ref(false)
const showForgot = ref(false)
const showHelp = ref(false)
const showPassword = ref(false)
const loginForm = reactive({ username: '', password: '', regionCode: '', unitCode: '', parentId: '' })
const rememberMe = ref(true)
const usernameError = ref('')
const passwordError = ref('')
const unitCodeError = ref('')
const parentIdError = ref('')
const errorMsg = ref('')
const shaking = ref(false)

const roles = [
  { key: 'ADMIN', icon: '🛡️', label: '管理员' },
  { key: 'TEACHER', icon: '🏅', label: '体育老师' },
  { key: 'CLASS_TEACHER', icon: '📚', label: '班主任' },
  { key: 'STUDENT', icon: '👨‍🎓', label: '学生' }
]

/** 不同身份对应不同品牌、配色、标题与默认账号，登录页本身即按角色区分 */
const SAAS_THEMES = {
  SERVER: {
    brand: '服务器管理平台', heroTitle: '服务器管理控制台',
    heroSub: '统一监管组织代码、服务运行、数据库状态、导出审核与入驻扫描',
    features: ['组织与单位代码全局视图', '服务运行 · 数据库健康监控', '地区导出审核与压缩包下载', '入驻上传安全扫描与异步任务'],
    gradient: 'linear-gradient(145deg, #0f172a 0%, #1e3a8a 50%, #312e81 100%)',
    formTitle: '服务器管理员登录', formSubtitle: '仅服务器管理员可进入本控制台',
    btnText: '进入服务器管理平台', defaultAccount: 'super / super123'
  },
  REGION: {
    brand: '地区管理平台', heroTitle: '地区管理控制台',
    heroSub: '统筹下属单位、地区联赛与数据导出申请',
    features: ['下属单位与单位代码管理', '是否举办联赛 · 一键进入编排', '地区数据导出申请与下载', '入驻资料上传与安全扫描'],
    gradient: 'linear-gradient(145deg, #0f172a 0%, #0f766e 50%, #115e59 100%)',
    formTitle: '地区管理员登录', formSubtitle: '请输入地区管理员账号与上级组织 ID',
    btnText: '进入地区管理平台', defaultAccount: 'root / root123'
  },
  UNIT_ADMIN: {
    brand: '单位管理台', heroTitle: '单位运动会管理',
    heroSub: '管理本单位报名、编排、成绩与秩序册',
    features: ['本单位班级与运动员名单', '赛程 · 道次 · 成绩编排', '秩序册设计与报表导出', '大语言模型辅助编排'],
    gradient: 'linear-gradient(145deg, #0f172a 0%, #1e40af 50%, #0e7490 100%)',
    formTitle: '单位管理员登录', formSubtitle: '管理本单位运动会，有上级地区需填写上级 ID',
    btnText: '进入单位管理台', defaultAccount: 'admin / admin123'
  },
  MEMBER: {
    brand: '运动会编排', heroTitle: '运动会智能编排系统',
    heroSub: '从班级名单到成绩排名，一站式赛事管理',
    features: ['多角色协作：体育老师 / 班主任 / 学生', 'Excel 智能导入导出', '道次编排 · 项目编排 · 排名积分', '规则完全自定义'],
    gradient: 'linear-gradient(145deg, #0f172a 0%, #1e3a8a 50%, #1e40af 100%)',
    formTitle: '单位成员登录', formSubtitle: '先填区组织代码（可空）与单位代码，再输入账号密码',
    btnText: '进入运动会编排', defaultAccount: 'admin / admin123'
  }
}

const theme = computed(() => {
  if (saasEnabled.value) return SAAS_THEMES[saasEntry.value] || SAAS_THEMES.SERVER
  return {
    brand: '运动会编排', heroTitle: '运动会智能编排系统',
    heroSub: '从班级名单到成绩排名，一站式赛事管理',
    features: ['多角色协作：管理员 / 体育老师 / 班主任 / 学生', 'Excel 智能导入导出', '道次编排 · 项目编排 · 排名积分', '规则完全自定义'],
    gradient: 'linear-gradient(145deg, #0f172a 0%, #1e3a8a 50%, #1e40af 100%)',
    formTitle: '登录系统', formSubtitle: '选择角色，输入账号密码',
    btnText: ({ ADMIN: '管理员登录', TEACHER: '体育老师登录', CLASS_TEACHER: '班主任登录', STUDENT: '学生登录' }[activeRole.value] || '登录'),
    defaultAccount: 'admin / admin123'
  }
})
const btnText = computed(() => theme.value.btnText)

function shake() {
  shaking.value = false
  requestAnimationFrame(() => { shaking.value = true })
  setTimeout(() => { shaking.value = false }, 500)
}

async function handleLogin() {
  usernameError.value = ''
  passwordError.value = ''
  unitCodeError.value = ''
  parentIdError.value = ''
  errorMsg.value = ''

  let valid = true
  if (saasEnabled.value && saasEntry.value === 'MEMBER' && !loginForm.unitCode.trim()) {
    unitCodeError.value = '请先填写单位代码'
    valid = false
  }
  if (saasEnabled.value && saasEntry.value === 'REGION' && !loginForm.parentId.trim()) {
    parentIdError.value = '地区管理员必须填写上级服务器组织 ID'
    valid = false
  }
  if (!loginForm.username || loginForm.username.length < 3) {
    usernameError.value = loginForm.username ? '用户名长度不能少于3个字符' : '请输入用户名'
    valid = false
  }
  if (!loginForm.password || loginForm.password.length < 6) {
    passwordError.value = loginForm.password ? '密码长度不能少于6个字符' : '请输入密码'
    valid = false
  }
  if (!valid) { shake(); return }

  const extra = {}
  if (saasEnabled.value) {
    extra.entry = saasEntry.value
    if (saasEntry.value === 'MEMBER') {
      extra.regionCode = loginForm.regionCode.trim()
      extra.unitCode = loginForm.unitCode.trim()
    } else if (loginForm.parentId.trim()) {
      const pid = Number(loginForm.parentId.trim())
      if (!Number.isInteger(pid) || pid <= 0) {
        parentIdError.value = '上级组织 ID 必须是正整数'
        shake()
        return
      }
      extra.parentId = pid
    }
  }

  loading.value = true
  try {
    const r = await authStore.login(loginForm.username, loginForm.password, extra)
    if (r.success) {
      if (rememberMe.value) {
        localStorage.setItem('saved_username', loginForm.username)
        localStorage.setItem('saved_role', activeRole.value)
      } else {
        localStorage.removeItem('saved_username')
        localStorage.removeItem('saved_role')
      }
      ElMessage.success('登录成功')
      const anomaly = r.data?.anomaly
      if (anomaly?.abnormal) {
        await ElMessageBox.alert(
          `${anomaly.reason || '检测到新设备/新环境登录'}。\n当前环境：${anomaly.browser} / ${anomaly.os} / ${anomaly.device}，IP：${anomaly.ip}。\n若非本人操作，请立即修改密码或联系管理员。`,
          `异常登录提醒（风险等级 ${anomaly.riskLevel || 'MEDIUM'}）`,
          { confirmButtonText: '我知道了', type: 'warning', customClass: 'anomaly-login-alert' }
        ).catch(() => {})
      } else if (anomaly?.firstLogin) {
        ElMessage.info('首次登录，已记录当前设备环境作为安全基线')
      }
      const role = authStore.userRole
      if (saasEnabled.value) {
        if (role === 'SUPER_ADMIN') router.push('/server/overview')
        else if (role === 'REGION_ADMIN') router.push('/region/overview')
        else if (role === 'UNIT_ADMIN') router.push('/unit/overview')
        else if (role === 'TEACHER') router.push('/teacher/dashboard')
        else if (role === 'CLASS_TEACHER') router.push('/class-teacher/dashboard')
        else if (role === 'REFEREE') router.push('/referee/dashboard')
        else router.push('/student/home')
      } else {
        if (role === 'TEACHER' || role === 'SUPER_ADMIN') router.push('/teacher/dashboard')
        else if (role === 'CLASS_TEACHER') router.push('/class-teacher/dashboard')
        else if (role === 'REFEREE') router.push('/referee/dashboard')
        else router.push('/student/home')
      }
    } else {
      errorMsg.value = r.message || '登录失败'
      shake()
    }
  } catch {
    errorMsg.value = '网络错误，请重试'
    shake()
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  request.get('/auth/saas-status', { _skipAuthRefresh: true })
    .then(res => { saasEnabled.value = !!res?.enabled })
    .catch(() => { saasEnabled.value = false })
  const savedUsername = localStorage.getItem('saved_username')
  const savedRole = localStorage.getItem('saved_role')
  if (savedUsername) {
    loginForm.username = savedUsername
    rememberMe.value = true
  }
  if (savedRole && roles.find(r => r.key === savedRole)) {
    activeRole.value = savedRole
  }
})
</script>

<style scoped>
*, *::before, *::after { box-sizing: border-box; margin: 0; padding: 0; }

.login-root {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 1fr 1fr;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, "Noto Sans SC", sans-serif;
  -webkit-font-smoothing: antialiased;
}
@media (max-width: 1024px) {
  .login-root { grid-template-columns: 1fr; }
}

/* ========== Left Panel ========== */
.leftPanel {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 48px;
  background: linear-gradient(145deg, #0f172a 0%, #1e3a8a 50%, #1e40af 100%);
  overflow: hidden;
}
@media (max-width: 1024px) {
  .leftPanel { display: none; }
}

.leftTop {
  position: relative;
  z-index: 20;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 20px;
  font-weight: 700;
  color: #ffffff;
  letter-spacing: 0.5px;
}

.brandMark {
  width: 40px; height: 40px;
  border-radius: 10px;
  background: rgba(255,255,255,0.12);
  border: 1px solid rgba(255,255,255,0.2);
  display: flex; align-items: center; justify-content: center;
  flex-shrink: 0;
  backdrop-filter: blur(8px);
}

.brandName {
  color: #ffffff;
  font-size: 20px; font-weight: 700;
  letter-spacing: 1px;
}

.leftBody {
  position: relative;
  z-index: 20;
  max-width: 440px;
  margin: auto 0;
}

.heroTitle {
  font-size: 34px;
  font-weight: 800;
  color: #fff;
  line-height: 1.3;
  margin-bottom: 14px;
  letter-spacing: -0.02em;
}

.heroSub {
  font-size: 15px;
  color: rgba(255,255,255,0.7);
  margin-bottom: 32px;
}

.featureList {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.featureList li {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  color: rgba(255,255,255,0.85);
}

.dot {
  width: 6px; height: 6px;
  border-radius: 50%;
  background: #22d3ee;
  flex-shrink: 0;
  box-shadow: 0 0 8px rgba(34,211,238,0.8);
}

.decorBlur1 {
  position: absolute;
  top: 15%; right: 10%;
  width: 300px; height: 300px;
  background: rgba(59,130,246,0.25);
  border-radius: 50%;
  filter: blur(80px);
  pointer-events: none; z-index: 0;
}

.decorBlur2 {
  position: absolute;
  bottom: 10%; left: 5%;
  width: 400px; height: 400px;
  background: rgba(30,64,175,0.3);
  border-radius: 50%;
  filter: blur(100px);
  pointer-events: none; z-index: 0;
}

.decorGrid {
  position: absolute; inset: 0;
  background-image:
    linear-gradient(rgba(255,255,255,0.03) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255,255,255,0.03) 1px, transparent 1px);
  background-size: 40px 40px;
  pointer-events: none; z-index: 1;
}

/* ========== Right Panel ========== */
.rightPanel {
  display: flex; align-items: center; justify-content: center;
  padding: 48px;
  background:
    radial-gradient(circle at 20% 0%, rgba(241,245,255,0.9), transparent 35%),
    radial-gradient(circle at 90% 80%, rgba(221,255,246,0.9), transparent 40%),
    linear-gradient(160deg, #f8fafc 0%, #eef2ff 52%, #ecfeff 100%);
}

.formWrapper {
  width: 100%; max-width: 450px;
  border-radius: 24px;
  background: rgba(255,255,255,0.86);
  border: 1px solid rgba(148,163,184,0.24);
  box-shadow: 0 24px 50px rgba(30,41,59,0.12);
  backdrop-filter: blur(14px);
  padding: 36px 32px 30px;
}

.formWrapper.shaking {
  animation: form-shake 0.4s ease;
}

@keyframes form-shake {
  0%, 100% { transform: translateX(0); }
  20% { transform: translateX(-8px); }
  40% { transform: translateX(8px); }
  60% { transform: translateX(-5px); }
  80% { transform: translateX(5px); }
}

.panelTag {
  margin: 0 0 16px; text-align: center;
  font-size: 11px; font-weight: 700;
  letter-spacing: 0.14em; color: var(--accent-green-text);
}

.mobileLogo {
  display: none;
  align-items: center; justify-content: center;
  gap: 8px;
  font-size: 18px; font-weight: 700;
  color: var(--text-primary); margin-bottom: 24px;
}
@media (max-width: 1024px) {
  .mobileLogo { display: flex; }
}

.mobileLogoIcon {
  width: 32px; height: 32px;
  border-radius: 8px;
  background: linear-gradient(135deg, #dbeafe 0%, #ccfbf1 100%);
  display: flex; align-items: center; justify-content: center;
}

.formHeader { text-align: center; margin-bottom: 24px; }

.formTitle {
  font-size: 28px; font-weight: 700;
  letter-spacing: -0.03em; color: #0b1220;
  margin: 0 0 8px 0; line-height: 1.3;
}

.formSubtitle {
  font-size: 14px; color: var(--text-muted);
  margin: 0; line-height: 1.6;
}

/* ========== Role selector ========== */
.roleRow {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
  margin-bottom: 24px;
}
.optional { font-size: 11px; font-weight: 400; color: var(--text-muted); text-transform: none; letter-spacing: 0; }

.roleItem {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 12px 4px;
  border-radius: 14px;
  border: 2px solid #e2e8f0;
  cursor: pointer;
  transition: all 0.2s;
  background: var(--bg-subtle);
}
.roleItem:hover { border-color: #93c5fd; background: var(--tint-primary); }
.roleItem.on {
  border-color: #3b82f6;
  background: var(--tint-primary);
  box-shadow: 0 2px 12px rgba(59,130,246,0.18);
}

.ri { font-size: 22px; }
.rl { font-size: 12px; font-weight: 600; color: var(--text-secondary); }

/* ========== Form ========== */
.inputGroup { margin-bottom: 20px; }

.fieldLabel {
  font-size: 13px; font-weight: 600;
  color: var(--text-secondary); margin-bottom: 6px;
  letter-spacing: 0.3px; text-transform: uppercase;
}

.inputWrapper {
  position: relative;
  display: flex; align-items: center;
  height: 50px;
  background: rgba(248,250,252,0.95);
  border: 1px solid #d8dee8;
  border-radius: 14px;
  transition: border-color 0.2s, box-shadow 0.2s, background 0.2s;
}
.inputWrapper:hover { border-color: #14b8a6; background: var(--bg-elevated); }
.inputWrapper:focus-within {
  border-color: #0f766e;
  box-shadow: 0 0 0 4px rgba(20,184,166,0.15);
  background: var(--bg-elevated);
}

.inputWrapper .prefixIcon {
  display: flex; align-items: center;
  padding-left: 14px; color: #94a3b8;
}

.inputWrapper input {
  flex: 1; height: 100%;
  border: none; outline: none;
  background: transparent;
  font-size: 14px; color: var(--text-primary);
  padding: 0 12px;
  font-family: inherit;
}
.inputWrapper input::placeholder { color: #9aa4b2; }

.eyeToggle {
  display: flex; align-items: center;
  padding-right: 14px;
  color: var(--text-muted); cursor: pointer;
  font-size: 16px; transition: color 0.2s;
  background: none; border: none;
}
.eyeToggle:hover { color: var(--accent-green-text); }

.fieldError {
  font-size: 13px; color: var(--accent-red-text); margin-top: 4px;
}

.errorBox {
  padding: 11px 14px; font-size: 13px;
  color: var(--accent-red-text); background: var(--tint-danger);
  border: 1px solid #fecdd3; border-radius: 12px;
  margin-bottom: 16px;
}

.submitBtn {
  width: 100%; height: 52px;
  font-size: 15px; font-weight: 600;
  border-radius: 14px;
  background: linear-gradient(135deg, #0f766e 0%, #14b8a6 55%, #22d3ee 100%);
  border: none; color: #fff;
  letter-spacing: 0.5px; cursor: pointer;
  box-shadow: 0 14px 26px rgba(15,118,110,0.24);
  transition: transform 0.2s, box-shadow 0.2s, opacity 0.2s;
  font-family: inherit;
  display: flex; align-items: center; justify-content: center; gap: 8px;
}
.submitBtn:hover { transform: translateY(-1px); box-shadow: 0 16px 28px rgba(15,118,110,0.32); }
.submitBtn:active { transform: translateY(1px); opacity: 0.85; }
.submitBtn:disabled { opacity: 0.6; cursor: not-allowed; transform: none; }

.footerHint {
  text-align: center; font-size: 12px;
  color: var(--text-muted); margin: 20px 6px 0; line-height: 1.6;
}

.versionLine {
  text-align: center; font-size: 11px; letter-spacing: .3px;
  color: var(--footer-text); margin: 10px 0 0;
  font-variant-numeric: tabular-nums;
}

@keyframes spin2 { to { rotate: 360deg; } }
.spin {
  width: 14px; height: 14px;
  border: 2px solid rgba(255,255,255,0.3);
  border-top-color: #fff;
  border-radius: 50%;
  animation: spin2 0.6s linear infinite;
  display: inline-block;
}
/* ========== 暗色 ==========
   rightPanel 是浅色渐变、formWrapper / inputWrapper 是半透明白，
   在深色主题下会形成大面积白块；这里整组替换为深色 equivalent。 */
html.dark .rightPanel {
  background:
    radial-gradient(circle at 20% 0%, rgba(59, 130, 246, 0.18), transparent 35%),
    radial-gradient(circle at 90% 80%, rgba(16, 185, 129, 0.14), transparent 40%),
    linear-gradient(160deg, #0f172a 0%, #16233b 52%, #0e2a33 100%);
}
html.dark .formWrapper {
  background: rgba(30, 41, 59, 0.9);
  border-color: rgba(148, 163, 184, 0.22);
  box-shadow: 0 24px 50px rgba(0, 0, 0, 0.55);
}
html.dark .inputWrapper {
  background: rgba(38, 51, 74, 0.95);
  border-color: #3c4b62;
}
html.dark .inputWrapper:hover { border-color: #14b8a6; background: #26334a; }
html.dark .inputWrapper:focus-within { background: #26334a; }
html.dark .inputWrapper input { color: var(--text-primary); }
html.dark .inputWrapper input::placeholder { color: #93a3b8; }
html.dark .prefixIcon { color: var(--text-muted); }
</style>

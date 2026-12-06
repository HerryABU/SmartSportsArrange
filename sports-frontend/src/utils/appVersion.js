/**
 * 应用版本号的权威来源：后端 jar 的清单版本（pom.xml）。
 *
 * 历史坑：页脚/登录页原只读 package.json，而 package.json 是「构建时内联」的。
 * 若某次发版只改了后端 pom.xml 并复用旧静态资源（3.0.3 就是这样），
 * 页面底部就会一直显示旧版本 v3.0.2，且编译、单测、冒烟都不会发现。
 *
 * 现在统一从 /api/system/health（permitAll，无需登录）取运行期真实版本；
 * 接口不可用（老版本后端 / 离线）时回退到构建时内联的 package.json。
 */
import pkg from '../../package.json'
import { apiBase } from './base'

const VERSION_RE = /^\d+\.\d+\.\d+/

export async function fetchAppVersion() {
  try {
    const resp = await fetch(`${apiBase()}/system/health`, { cache: 'no-store' })
    if (resp.ok) {
      const body = await resp.json()
      const v = body?.data?.version
      if (typeof v === 'string' && VERSION_RE.test(v)) return v
    }
  } catch (e) {
    // 接口不可用时静默回退，版本号展示绝不能把页面弄崩
  }
  return pkg.version
}

export default fetchAppVersion

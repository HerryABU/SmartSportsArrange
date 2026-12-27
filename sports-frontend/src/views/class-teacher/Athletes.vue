<template>
  <div class="ct-athletes" v-loading="loading">
    <!-- 页面头 -->
    <div class="pg-head rise-in">
      <div class="pg-titles">
        <span class="pg-ico">👥</span>
        <div>
          <h3 class="pg-title">班级名单</h3>
          <p class="pg-desc">本班花名册（Excel：学号|姓名|性别 导入自动创建学生账号与号码布）；如需新增不在名单中的同学可直接手动添加</p>
        </div>
      </div>
      <div class="pg-actions">
        <el-button type="success" @click="openAdd"><el-icon><Plus /></el-icon> 手动添加</el-button>
        <el-upload :with-credentials="true" :action="uploadUrl" :headers="uploadHeaders" :show-file-list="false" accept=".xlsx,.xls,.csv"
          :on-success="onImportSuccess" :before-upload="beforeUpload" style="display:inline-block">
          <el-button type="primary"><el-icon><Upload /></el-icon> Excel/CSV 导入</el-button>
        </el-upload>
        <el-button @click="downloadTemplate" plain><el-icon><DocumentCopy /></el-icon> 下载模板</el-button>
      </div>
    </div>

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>🏃 本班运动员 (共 {{ total }} 人)</span>
          <div class="header-tools">
            <el-input v-model="keyword" placeholder="搜索姓名 / 学号 / 号码布" clearable size="small" style="width:210px" :prefix-icon="Search" />
            <span class="header-hint">学号 = 学生登录账号</span>
          </div>
        </div>
      </template>

      <el-table :data="filteredRows" border stripe @row-click="openDetail" style="cursor:pointer">
        <el-table-column prop="name" label="姓名" /><el-table-column prop="gender" label="性别" width="60"><template #default="{row}"><el-tag :type="row.gender==='M'?'primary':'danger'" size="small">{{row.gender==='M'?'男':row.gender==='F'?'女':row.gender}}</el-tag></template></el-table-column>
        <el-table-column prop="studentNo" label="学号" width="120" /><el-table-column prop="number" label="号码布" width="100" />
        <el-table-column prop="grade" label="年级" width="80" /><el-table-column label="状态" width="80"><template #default="{row}"><el-tag :type="row.status==='normal'?'success':'warning'" size="small">{{row.status==='normal'?'正常':row.status}}</el-tag></template></el-table-column>
      </el-table>
      <el-empty v-if="!filteredRows.length && !loading" description="暂无符合条件的运动员" :image-size="70" />
      <div class="pagination-wrap" style="margin-top:12px"><el-pagination v-model:current-page="page" v-model:page-size="size" :total="total" layout="total,prev,pager,next" @current-change="fetchData"/></div>
    </el-card>

    <!-- 手动添加抽屉 -->
    <el-drawer v-model="showAdd" title="手动添加运动员" size="min(420px, 92vw)" :close-on-click-modal="false">
      <el-form :model="form" label-width="80px">
        <el-form-item label="姓名" required><el-input v-model="form.name" placeholder="姓名"/></el-form-item>
        <el-form-item label="性别" required>
          <el-select v-model="form.gender" style="width:100%"><el-option label="男" value="M"/><el-option label="女" value="F"/></el-select>
        </el-form-item>
        <el-form-item label="学号" required><el-input v-model="form.studentId" placeholder="学号（也是登录账号）"/></el-form-item>
      </el-form>
      <template #footer><div class="drawer-footer"><el-button @click="showAdd=false">取消</el-button><el-button type="primary" @click="doAdd" :loading="adding">确定</el-button></div></template>
    </el-drawer>

    <!-- 运动员详情抽屉 -->
    <el-drawer v-model="detailVisible" title="运动员档案" size="min(420px, 92vw)">
      <el-descriptions v-if="detailAthlete" :column="1" border size="small">
        <el-descriptions-item label="姓名">{{ detailAthlete.name }}</el-descriptions-item>
        <el-descriptions-item label="性别">{{ detailAthlete.gender === 'M' ? '男' : detailAthlete.gender === 'F' ? '女' : detailAthlete.gender }}</el-descriptions-item>
        <el-descriptions-item label="学号">{{ detailAthlete.studentNo || '-' }}</el-descriptions-item>
        <el-descriptions-item label="号码布">{{ detailAthlete.number || '-' }}</el-descriptions-item>
        <el-descriptions-item label="年级">{{ detailAthlete.grade || '-' }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ detailAthlete.status === 'normal' ? '正常' : (detailAthlete.status || '-') }}</el-descriptions-item>
      </el-descriptions>
      <div class="detail-hint">学号即学生登录账号；号码布由体育老师设置的号码规则生成。</div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import { Upload, DocumentCopy, Plus, Search } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'
import { useAuthStore } from '@/stores/auth'

const authStore=useAuthStore();const loading=ref(false);const tableData=ref([])
const page=ref(1);const size=ref(50);const total=ref(0);const showAdd=ref(false);const adding=ref(false)
const keyword=ref('');const detailVisible=ref(false);const detailAthlete=ref(null)
function openDetail(row){detailAthlete.value=row;detailVisible.value=true}
const form=reactive({name:'',gender:'M',studentId:''})
const filteredRows=computed(()=>{
  const kw=keyword.value.trim().toLowerCase()
  if(!kw)return tableData.value
  return tableData.value.filter(r=>(r.name||'').toLowerCase().includes(kw)
    ||(r.studentNo||'').toLowerCase().includes(kw)||(r.number||'').toLowerCase().includes(kw))
})
const uploadUrl=apiBase()+'/class-teacher/import-roster';const uploadHeaders = { 'X-Requested-With': 'XMLHttpRequest' }
function beforeUpload(f){
  const ok = /\.(xlsx|xls|csv)$/i.test(f.name || '')
  if(!ok)ElMessage.error('请上传 .xlsx / .xls / .csv 文件')
  return ok
}
function onImportSuccess(r){
  if(r?.code===200){
    const d=r.data||{}
    ElMessage.success(`导入：学生${d.createdUsers||0}个，运动员${d.createdAthletes||0}个`)
    fetchData()
  }else ElMessage.error(r?.message||'失败')
}
function downloadTemplate(){const t='学号,姓名,性别\n2024001,张三,男\n2024002,李四,女\n';const b=new Blob(['\uFEFF'+t],{type:'text/csv'});const u=URL.createObjectURL(b);const a=document.createElement('a');a.href=u;a.download='名单模板.csv';a.click();URL.revokeObjectURL(u)}

function openAdd(){form.name='';form.gender='M';form.studentId='';showAdd.value=true}
async function doAdd(){
  if(!form.name||!form.studentId){ElMessage.warning('请填写完整');return}
  adding.value=true
  try{
    await request.post('/class-teacher/athlete',{studentId:form.studentId,name:form.name,gender:form.gender})
    ElMessage.success('添加成功');showAdd.value=false;fetchData()
  }catch(e){console.error(e)}
  finally{adding.value=false}
}

async function fetchData(){loading.value=true;try{const r=await request.get('/class-teacher/athletes',{params:{page:page.value,size:size.value}});tableData.value=r.records||[];total.value=r.total||0}catch(e){console.error(e)}finally{loading.value=false}}
onMounted(()=>fetchData())
</script>

<style scoped>
.ct-athletes{display:flex;flex-direction:column;gap:12px}
.card-header{display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap}
.header-tools{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.header-hint{font-size:12px;color: var(--text-muted)}
.drawer-footer{display:flex;justify-content:flex-end;gap:8px}
.detail-hint{margin-top:12px;font-size:12px;color:var(--text-muted);line-height:1.6}
</style>

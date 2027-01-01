<template>
  <component :is="panelComponent" />
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import SaasOverviewPanel from '@/views/teacher/system/components/saas/SaasOverviewPanel.vue'
import RegionOverviewPanel from './RegionOverviewPanel.vue'
import UnitOverviewPanel from './UnitOverviewPanel.vue'
import SaasOrganizationsPanel from '@/views/teacher/system/components/saas/SaasOrganizationsPanel.vue'
import SaasLeaguePanel from '@/views/teacher/system/components/saas/SaasLeaguePanel.vue'
import SaasExportsPanel from '@/views/teacher/system/components/saas/SaasExportsPanel.vue'
import SaasTasksPanel from '@/views/teacher/system/components/saas/SaasTasksPanel.vue'
import SaasOnboardingPanel from '@/views/teacher/system/components/saas/SaasOnboardingPanel.vue'
import SaasLogsPanel from '@/views/teacher/system/components/saas/SaasLogsPanel.vue'

const route = useRoute()
const PANELS = {
  overview: SaasOverviewPanel,
  regionOverview: RegionOverviewPanel,
  unitOverview: UnitOverviewPanel,
  organizations: SaasOrganizationsPanel,
  leagues: SaasLeaguePanel,
  exports: SaasExportsPanel,
  tasks: SaasTasksPanel,
  onboarding: SaasOnboardingPanel,
  logs: SaasLogsPanel
}
const panelComponent = computed(() => PANELS[route.meta?.panel] || SaasOverviewPanel)
</script>

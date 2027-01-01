package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地区管理员工作台聚合：本地区组织代码、下属单位清单、联赛届、地区导出、入驻上传与异步任务。
 *
 * <p>不暴露服务器运行指标与数据库连接信息，与服务器管理员总览严格分离。</p>
 */
@Service
@RequiredArgsConstructor
public class SaasRegionOverviewService {

    private final SaasProperties properties;
    private final SaasOrganizationRepository orgRepository;
    private final SaasOrganizationScopeService scopeService;
    private final SaasExportArchiveService exportService;
    private final SaasOnboardingService onboardingService;
    private final SaasAsyncTaskService taskService;
    private final SaasLeagueService leagueService;

    public Map<String, Object> overview() {
        if (!properties.isEnabled()) {
            throw BusinessException.forbidden("SaaS 模式未启用（sports.saas.enabled=false）");
        }
        SaasOrganization self = scopeService.currentOrg();
        if (self == null || !SaasOrganization.LEVEL_REGION.equals(self.getLevel())) {
            throw BusinessException.forbidden("仅地区管理员可查看地区工作台");
        }
        String code = self.getCode();
        List<SaasOrganization> visible = scopeService.visibleOrganizations();
        List<Map<String, Object>> units = visible.stream()
                .filter(o -> SaasOrganization.LEVEL_UNIT.equals(o.getLevel()))
                .map(this::toOrgMap).toList();
        List<Map<String, Object>> exports = exportService.list(self.getId(), false);
        List<Map<String, Object>> onboardings = onboardingService.list(code, false);
        List<Map<String, Object>> tasks = taskService.list(code, false);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("region", toOrgMap(self));
        out.put("units", units);
        out.put("unitCount", units.size());
        out.put("activeUnitCount", units.stream().filter(u -> SaasOrganization.STATUS_ACTIVE.equals(u.get("status"))).count());
        out.put("pendingUnitCount", units.stream().filter(u -> SaasOrganization.STATUS_PENDING.equals(u.get("status"))).count());
        out.put("leagues", leagueService.list());
        out.put("exports", exports);
        out.put("onboarding", onboardings);
        out.put("tasks", tasks);
        out.put("exportTtlDays", properties.getExportTtlDays());
        return out;
    }

    private Map<String, Object> toOrgMap(SaasOrganization o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("code", o.getCode());
        m.put("name", o.getName());
        m.put("level", o.getLevel());
        m.put("parentId", o.getParentId());
        m.put("parentCode", o.getParentCode());
        m.put("regionCode", o.getRegionCode());
        m.put("unitCode", o.getUnitCode());
        m.put("leagueEnabled", Boolean.TRUE.equals(o.getLeagueEnabled()));
        m.put("leagueMeetId", o.getLeagueMeetId());
        m.put("status", o.getStatus());
        m.put("contact", o.getContact());
        return m;
    }
}

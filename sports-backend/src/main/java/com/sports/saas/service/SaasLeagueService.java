package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.entity.meet.SportsMeet;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import com.sports.service.meet.MeetService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地区联赛编排入口：区域管理员决定是否举办联赛，开启后建立联赛届并激活为当前届，
 * 直接进入现有分组分道与赛程编排逻辑（/teacher/schedule → /api/schedule/auto）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasLeagueService {

    private final SaasProperties properties;
    private final SaasOrganizationRepository orgRepository;
    private final SaasOrganizationScopeService scopeService;
    private final MeetService meetService;

    public List<Map<String, Object>> list() {
        requireEnabled();
        return scopeService.visibleOrganizations().stream()
                .filter(o -> SaasOrganization.LEVEL_REGION.equals(o.getLevel()))
                .map(this::toMap).toList();
    }

    @Transactional
    public Map<String, Object> start(Map<String, Object> body) {
        requireEnabled();
        Object idObj = body.get("regionOrgId");
        Long regionOrgId = idObj == null ? null : Long.valueOf(String.valueOf(idObj).trim());
        SaasOrganization region;
        if (regionOrgId != null) {
            region = orgRepository.findById(regionOrgId)
                    .orElseThrow(() -> BusinessException.notFound("地区组织不存在"));
        } else {
            region = scopeService.currentOrg();
            if (region == null) throw BusinessException.badRequest("请指定地区组织");
        }
        if (!SaasOrganization.LEVEL_REGION.equals(region.getLevel())) {
            throw BusinessException.badRequest("仅地区组织可举办联赛");
        }
        scopeService.assertCanManageRegion(region);
        if (!SaasOrganization.STATUS_ACTIVE.equals(region.getStatus())) {
            throw BusinessException.forbidden("地区组织尚未通过审核");
        }
        List<SaasOrganization> units = subUnits(region);
        if (units.isEmpty()) {
            throw BusinessException.badRequest("该地区下暂无已通过审核的单位组织，无法举办联赛");
        }

        SportsMeet meet = null;
        if (Boolean.TRUE.equals(region.getLeagueEnabled()) && region.getLeagueMeetId() != null) {
            meet = meetService.getActive().filter(m -> m.getId().equals(region.getLeagueMeetId())).orElse(null);
            if (meet == null) {
                try { meet = meetService.getById(region.getLeagueMeetId()); }
                catch (Exception ignored) { meet = null; }
            }
        }
        if (meet == null) {
            meet = createLeagueMeet(region, body);
            region.setLeagueEnabled(true);
            region.setLeagueMeetId(meet.getId());
            orgRepository.save(region);
        } else {
            meetService.setActive(meet.getId());
        }
        log.info("[saas-league] 地区 {} 进入联赛编排，届={} 参与单位={}",
                region.getCode(), meet.getName(), units.size());

        Map<String, Object> out = toMap(region);
        out.put("meetId", meet.getId());
        out.put("meetName", meet.getName());
        out.put("leagueName", meet.getLeagueName());
        out.put("unitCount", units.size());
        out.put("units", units.stream().map(u -> Map.of("code", u.getCode(), "name", u.getName())).toList());
        out.put("arrangeUrl", "/teacher/schedule");
        out.put("arrangeApi", "/api/schedule/auto");
        return out;
    }

    private SportsMeet createLeagueMeet(SaasOrganization region, Map<String, Object> body) {
        SportsMeet active = meetService.getActive().orElse(null);
        int edition = active != null && active.getEdition() != null ? active.getEdition() + 1 : 1;
        String season = str(body.get("season"), "联赛");
        String leagueName = str(body.get("leagueName"), region.getName() + "运动会联赛");
        String name = SportsMeet.composeName(edition, season);
        // 名称冲突时递增届次，避免重复创建报错
        while (existsMeetName(name)) {
            edition++;
            name = SportsMeet.composeName(edition, season);
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("edition", edition);
        req.put("season", season);
        req.put("year", LocalDate.now().getYear());
        req.put("location", str(body.get("location"), "地区主赛场"));
        req.put("regionCode", region.getRegionCode() != null ? region.getRegionCode() : region.getCode());
        req.put("unitCode", null);
        req.put("leagueEnabled", true);
        req.put("leagueName", leagueName);
        req.put("active", true);
        return meetService.create(req);
    }

    private boolean existsMeetName(String name) {
        return meetService.list().stream().anyMatch(m -> name.equals(m.getName()));
    }

    private List<SaasOrganization> subUnits(SaasOrganization region) {
        return orgRepository.findByParentId(region.getId()).stream()
                .filter(o -> SaasOrganization.LEVEL_UNIT.equals(o.getLevel())
                        && SaasOrganization.STATUS_ACTIVE.equals(o.getStatus()))
                .toList();
    }

    private Map<String, Object> toMap(SaasOrganization o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("code", o.getCode());
        m.put("name", o.getName());
        m.put("regionCode", o.getRegionCode());
        m.put("leagueEnabled", Boolean.TRUE.equals(o.getLeagueEnabled()));
        m.put("leagueMeetId", o.getLeagueMeetId());
        m.put("unitCount", subUnits(o).size());
        return m;
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) throw BusinessException.forbidden("SaaS 模式未启用");
    }

    private static String str(Object v, String def) {
        if (v == null || String.valueOf(v).isBlank()) return def;
        return String.valueOf(v).trim();
    }
}

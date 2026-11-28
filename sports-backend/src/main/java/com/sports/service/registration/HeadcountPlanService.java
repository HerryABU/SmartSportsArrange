package com.sports.service.registration;

import com.sports.entity.event.Event;
import com.sports.entity.registration.Registration;
import com.sports.repository.event.EventRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.schedule.core.math.HeatPlanMath;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 人数累计 → 几组几道 的对外口径。
 *
 * <p>班主任从下到上逐条上报时，人数来自已审核报名记录的累计；组委会用「人数统计」Excel
 * 插更后，Event.reportedHeadcount 成为权威值。两者都经 {@link HeatPlanMath} 折算为
 * 组数、每组道数与空出的两边道，接口输出即算法实际使用的口径，避免"看起来排了、实际没用"。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HeadcountPlanService {

    private final EventRepository eventRepository;
    private final RegistrationRepository registrationRepository;

    @Transactional(readOnly = true)
    public Map<String, Object> plans() {
        List<Map<String, Object>> rows = new ArrayList<>();
        int totalApproved = 0;
        int totalEffective = 0;
        for (Event e : eventRepository.findAll()) {
            if (e.getId() == null) continue;
            List<Registration> regs = registrationRepository.findApprovedByEventId(e.getId());
            int approved = regs.size();
            Map<String, Integer> byClass = new TreeMap<>();
            for (Registration r : regs) {
                if (r.getAthlete() == null) continue;
                String cls = r.getAthlete().getClassName();
                if (cls == null || cls.isBlank()) cls = "(未分班)";
                byClass.merge(cls, 1, Integer::sum);
            }
            int reported = e.getReportedHeadcount() != null && e.getReportedHeadcount() > 0
                    ? e.getReportedHeadcount() : 0;
            int effective = reported > 0 ? reported : approved;
            int capacity = capacityOf(e);
            HeatPlanMath.Plan plan = HeatPlanMath.plan(effective, e.getMaxPerHeat(), capacity);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("eventId", e.getId());
            m.put("eventCode", e.getCode());
            m.put("eventName", e.getName());
            m.put("neededPerHeat", plan.neededPerHeat());
            m.put("capacity", capacity);
            m.put("approvedCount", approved);
            m.put("reportedHeadcount", reported);
            m.put("effectiveCount", effective);
            m.put("countSource", reported > 0 ? "excel_headcount" : "class_teacher_upload");
            m.put("lanesPerHeat", plan.lanesPerHeat());
            m.put("heats", plan.heats());
            m.put("usedLanes", plan.lanes());
            m.put("emptyEdgeLanes", plan.emptyEdgeLanes());
            m.put("byClass", byClass);
            rows.add(m);
            totalApproved += approved;
            totalEffective += effective;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("events", rows);
        out.put("totalApproved", totalApproved);
        out.put("totalEffective", totalEffective);
        out.put("laneRule", "每组几道=min(每组需要人数,场地容量)；组数=ceil(实际上报人数/每组几道)；不满员组从中间向两翼排，两边道不选");
        return out;
    }

    /** 场地容量口径必须与 ScheduleAnalysisMath / ArrangementAllocator 一致 */
    private static int capacityOf(Event e) {
        if (Boolean.FALSE.equals(e.getTrack())) return 8;
        if (e.getLaneCount() != null && e.getLaneCount() > 0) return e.getLaneCount();
        if (e.getDefaultLanes() != null && e.getDefaultLanes() > 0) return e.getDefaultLanes();
        return 8;
    }
}

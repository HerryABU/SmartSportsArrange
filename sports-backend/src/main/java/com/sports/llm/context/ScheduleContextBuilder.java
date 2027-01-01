package com.sports.llm.context;

import com.sports.entity.event.Event;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.meet.SportsMeet;
import com.sports.entity.orderbook.OrderBookSection;
import com.sports.entity.registration.Registration;
import com.sports.entity.venue.Venue;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.meet.SportsMeetRepository;
import com.sports.repository.orderbook.OrderBookSectionRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.venue.VenueRepository;
import com.sports.service.meet.MeetScopeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 从当前届次读取真实业务数据，拼装为有界的 Markdown 上下文。
 *
 * <p>此组件只读，不改动任何业务数据；所有输出数字均来自数据库，不作臆测。</p>
 */
@Component
@RequiredArgsConstructor
public class ScheduleContextBuilder {

    private final SportsMeetRepository meetRepository;
    private final EventRepository eventRepository;
    private final VenueRepository venueRepository;
    private final RegistrationRepository registrationRepository;
    private final EventScheduleRepository scheduleRepository;
    private final OrderBookSectionRepository sectionRepository;
    private final MeetScopeService meetScopeService;

    private static final int MAX_ITEMS = 80;
    private static final int MAX_SCHEDULE_ROWS = 60;

    /** 赛程辅助场景上下文 */
    @Transactional(readOnly = true)
    public String scheduleContext() {
        Long meetId = meetScopeService.currentMeetId();
        StringBuilder sb = new StringBuilder("## 当前届次上下文\n\n");
        SportsMeet meet = meetId == null ? null : meetRepository.findById(meetId).orElse(null);
        if (meet == null) {
            return sb.append("（未找到当前届次）\n").toString();
        }
        sb.append("- 届次：").append(meet.getName()).append("（id=").append(meet.getId())
                .append("，日期：").append(meet.getStartDate()).append(" ~ ").append(meet.getEndDate()).append("）\n");

        List<Venue> venues = venueRepository.findAllByOrderBySortOrderAsc();
        sb.append("- 场地（并行上限）：");
        if (venues.isEmpty()) sb.append("（未配置）");
        else sb.append(venues.stream().limit(20)
                .map(v -> (v.getName() == null ? v.getCode() : v.getName())
                        + "(" + safe(v.getCode()) + ", parallelMax=" + v.getParallelMax() + ")")
                .collect(Collectors.joining("、")));
        sb.append("\n\n");

        List<Event> events = eventRepository.findByIsEnabledTrueOrderBySortOrderAsc();
        Map<Long, Integer> approved = new LinkedHashMap<>();
        if (meetId != null && !events.isEmpty()) {
            List<Long> ids = events.stream().map(Event::getId).toList();
            for (Registration r : registrationRepository.findApprovedByEventIds(ids)) {
                if (r.getEvent() != null && r.getEvent().getId() != null) {
                    approved.merge(r.getEvent().getId(), 1, Integer::sum);
                }
            }
        }
        sb.append("### 启用项目（前 ").append(Math.min(MAX_ITEMS, events.size())).append(" 项，共 ").append(events.size()).append(" 项）\n");
        sb.append("| 项目 | 编码 | 径/田 | 时长(分) | 每组人数 | 道数 | 默认场地 | 已审核报名 |\n");
        sb.append("|---|---|---|---|---|---|---|---|\n");
        for (Event e : events.subList(0, Math.min(MAX_ITEMS, events.size()))) {
            sb.append("| ").append(md(e.getName())).append(" | ").append(md(e.getCode()))
                    .append(" | ").append(Boolean.TRUE.equals(e.getTrack()) ? "径赛" : "田赛")
                    .append(" | ").append(e.getMaxDurationMinutes() == null ? "未知" : e.getMaxDurationMinutes())
                    .append(" | ").append(e.getMaxPerHeat() == null ? "未知" : e.getMaxPerHeat())
                    .append(" | ").append(e.getDefaultLanes() == null ? "未知" : e.getDefaultLanes())
                    .append(" | ").append(md(e.getDefaultVenueCode()))
                    .append(" | ").append(approved.getOrDefault(e.getId(), 0)).append(" |\n");
        }
        sb.append("\n");

        List<EventSchedule> schedules = scheduleRepository.findByMeetIdOrderByDayAscSortOrderAscStartTimeAsc(meetId);
        sb.append("### 已有赛程（前 ").append(Math.min(MAX_SCHEDULE_ROWS, schedules.size()))
                .append(" 条，共 ").append(schedules.size()).append(" 条）\n");
        sb.append("| 天 | 时段 | 开始 | 结束 | 项目 | 年级 | 场地 |\n|---|---|---|---|---|---|---|\n");
        for (EventSchedule s : schedules.subList(0, Math.min(MAX_SCHEDULE_ROWS, schedules.size()))) {
            sb.append("| ").append(s.getDay()).append(" | ").append(md(s.getTimeSlot()))
                    .append(" | ").append(md(s.getStartTime())).append(" | ").append(md(s.getEndTime()))
                    .append(" | ").append(s.getEvent() == null ? "" : md(s.getEvent().getName()))
                    .append(" | ").append(md(s.getGrade())).append(" | ").append(md(s.getVenue())).append(" |\n");
        }
        return sb.toString();
    }

    /** 秩序册辅助场景上下文 */
    @Transactional(readOnly = true)
    public String brochureContext() {
        Long meetId = meetScopeService.currentMeetId();
        StringBuilder sb = new StringBuilder("## 秩序册上下文\n\n");
        SportsMeet meet = meetId == null ? null : meetRepository.findById(meetId).orElse(null);
        if (meet != null) {
            sb.append("- 届次：").append(meet.getName())
                    .append("，地点：").append(md(meet.getLocation()))
                    .append("，日期：").append(meet.getStartDate()).append(" ~ ").append(meet.getEndDate())
                    .append("\n");
        }
        List<OrderBookSection> sections = meetId == null ? List.of() : sectionRepository.findByMeet(meetId);
        sb.append("- 目录（").append(sections.size()).append(" 节）：");
        sb.append(sections.stream().limit(40).map(OrderBookSection::getTitle)
                .collect(Collectors.joining(" / ")));
        sb.append("\n\n");
        return sb.toString();
    }

    private static String md(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\r", "").replace("\n", " ");
    }

    private static String safe(String s) {
        return md(s).isEmpty() ? "未设置" : md(s);
    }
}

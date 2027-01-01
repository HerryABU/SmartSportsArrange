package com.sports.service.excel.importing.rows;
import com.sports.common.util.Grades;
import com.sports.entity.event.Event;
import com.sports.entity.venue.Venue;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import com.sports.repository.event.EventRepository;
import com.sports.repository.venue.VenueRepository;
import com.sports.service.venue.VenueService;
import com.sports.service.clazz.GradeService;

import java.util.List;
import java.util.Map;

import static com.sports.service.excel.importing.support.ExcelParseUtils.*;

/**
 * 基础数据行处理器（grade、venue、event、eventsimple、headcount）。
 *
 * <p>从 {@code ExcelService} 拆出的行处理器组；分发入口仍在 {@code ExcelService.processRow}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventRowsProcessor {

    private final EventRepository eventRepository;
    private final VenueRepository venueRepository;
    private final VenueService venueService;
    private final GradeService gradeService;

    public void processGradeRow(Map<String, String> v) {
        String name = trimToNull(v.get("name"));
        if (name == null) throw new RuntimeException("年级名称为空");
        List<Map<String, Object>> grades = gradeService.getGrades();
        for (Map<String, Object> g : grades) {
            if (name.equals(String.valueOf(g.get("name")))) {
                throw new RuntimeException("年级已存在: " + name);
            }
        }
        Integer sortOrder = parseIntSafe(v.get("sortOrder"), null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("sortOrder", sortOrder != null ? sortOrder : grades.size() + 1);
        gradeService.addGrade(body);
    }

    public void processVenueRow(Map<String, String> v) {
        String code = trimToNull(v.get("code"));
        if (code == null) throw new RuntimeException("场地编码不能为空");
        if (venueRepository.existsByCode(code)) throw new RuntimeException("场地编码已存在: " + code);
        String name = trimToNull(v.get("name"));
        if (name == null) name = code;
        String type = trimToNull(v.get("type"));
        if (type == null) type = "other";
        Integer capacity = parseIntSafe(v.get("capacity"), null);
        Integer parallelMax = parseIntSafe(v.get("parallelMax"), null);
        Integer sortOrder = parseIntSafe(v.get("sortOrder"), null);
        Boolean enabled = parseBooleanSafe(v.get("enabled"), true);
        venueService.create(Venue.builder()
                .code(code).name(name).type(type)
                .capacity(capacity != null ? capacity : 1)
                .parallelMax(parallelMax != null ? parallelMax : 1)
                .sortOrder(sortOrder != null ? sortOrder : 0)
                .enabled(enabled != null ? enabled : true)
                .build());
    }

    public void processEventRow(Map<String, String> v) {
        String name = v.get("name");
        String code = v.get("code");
        if (name == null || code == null) throw new RuntimeException("项目名称和编码不能为空");
        if (eventRepository.existsByCode(code)) throw new RuntimeException("项目编码已存在: " + code);

        String category = trimToNull(v.get("category"));
        Boolean track = parseBooleanSafe(v.get("track"), null);
        Integer laneCount = parseIntSafe(v.get("laneCount"), null);
        // 田赛（是否田径=否）道次固定 0；径赛留空按 8 道
        if (Boolean.FALSE.equals(track) && laneCount == null) {
            laneCount = 0;
        }
        if (laneCount == null) {
            laneCount = track == null ? 8 : (track ? 8 : 0);
        }
        Integer teamMembers = parseIntSafe(v.get("teamMembers"), 0);
        Boolean team = parseBooleanSafe(v.get("team"), teamMembers != null && teamMembers > 1);
        Integer sortOrder = parseIntSafe(v.get("sortOrder"), 0);
        Integer need = parseIntSafe(v.get("maxPerHeat"), null);
        if (need == null || need <= 0) need = Boolean.FALSE.equals(track) ? 1 : 8;

        Event event = Event.builder()
                .name(name).code(code)
                .category(category)
                .track(track == null ? Boolean.TRUE : track)
                .laneCount(laneCount)
                .sortOrder(sortOrder == null ? 0 : sortOrder)
                .groupSize(parseIntSafe(v.get("groupSize"), null))
                .bundleGroup(trimToNull(v.get("bundleGroup")))
                .concurrency(parseIntSafe(v.get("concurrency"), null))
                .defaultVenueCode(trimToNull(v.get("defaultVenueCode")))
                .genderLimit(trimToNull(v.get("genderLimit")))
                .gradeGroup(trimToNull(v.get("gradeGroup")))
                .team(team == null ? Boolean.FALSE : team)
                .teamMembers(teamMembers == null ? 0 : teamMembers)
                .defaultVenue(trimToNull(v.get("defaultVenue")))
                .maxDurationMinutes(parseIntSafe(v.get("maxDurationMinutes"), null))
                .intervalMinutes(parseIntSafe(v.get("intervalMinutes"), null))
                .refereesPerGroup(parseIntSafe(v.get("refereesPerGroup"), 0))
                .drawLots(parseBooleanSafe(v.get("drawLots"), Boolean.FALSE))
                .maxParticipants(parseIntSafe(v.get("maxParticipants"), null))
                .maxPerHeat(need)
                .reportedHeadcount(parseIntSafe(v.get("reportedHeadcount"), null))
                .defaultLanes(laneCount)
                .scoringType(v.get("scoringType") != null ? v.get("scoringType") : "global")
                .record(trimToNull(v.get("record")))
                .isEnabled(true).build();
        if (reviveIfDeleted(code, event) == null) eventRepository.save(event);
    }

    public Event reviveIfDeleted(String code, Event fresh) {
        if (code == null || code.isBlank()) return null;
        List<Event> deleted = eventRepository.findDeletedByCode(code);
        if (deleted.isEmpty()) return null;
        Event old = deleted.get(0);
        if (eventRepository.restore(old.getId()) <= 0) return null;
        Event target = eventRepository.findById(old.getId())
                .orElseThrow(() -> new IllegalStateException("项目恢复失败: " + old.getId()));
        BeanUtils.copyProperties(fresh, target, "id", "createdAt", "deletedAt");
        target.setUpdatedAt(LocalDateTime.now());
        return eventRepository.save(target);
    }

    public void processEventSimpleRow(Map<String, String> v) {
        String name = v.get("eventName");
        String code = v.get("eventCode");
        if (name == null || code == null) throw new RuntimeException("项目名称和编码不能为空");
        if (eventRepository.existsByCode(code)) throw new RuntimeException("项目编码已存在: " + code);

        String category = trimToNull(v.get("category"));
        Integer need = parseIntSafe(v.get("maxPerHeat"), null);
        // 「每组人数」列已映射到 maxPerHeat（每组需要人数，决定组数/道数）；团体判定仍需「每组几人」口径。
        // 未显式给出 teamMembers（如手动指定「团体人数」列）时回退到 need，
        // 避免照模板填 4×100 接力(4)/拔河(15) 时被误判为个人项目。
        Integer teamMembers = parseIntSafe(v.get("teamMembers"), need != null ? need : 0);
        Integer concurrency = parseIntSafe(v.get("concurrency"), null);
        Integer perBatch = parseIntSafe(v.get("perBatchMinutes"), null);
        String venueCode = trimToNull(v.get("defaultVenueCode"));
        // 项目地点（显示名）：额外别名库「项目地点」→ defaultVenue
        String defaultVenue = trimToNull(v.get("defaultVenue"));
        // 场地容量（径赛=跑道数）：额外别名库「场地容量」→ laneCount；显式给出时优先于「每批组数」推导
        Integer capacity = parseIntSafe(v.get("laneCount"), null);
        // 「性别」列在精简模板里叫「性别」（不是「性别限制」）：两个键都认，避免整列性别丢失
        String gender = trimToNull(v.get("gender"));
        if (gender == null) {
            gender = trimToNull(v.get("genderLimit"));
        }
        Integer maxParticipants = parseIntSafe(v.get("maxParticipants"), null);

        // 7列精简模板不含「是否田径」列，由项目类型推断径赛/田赛/趣味/球类，复用现有字段；
        // 项目类型留空时沿用实体默认 track=true（径赛口径），避免「场地容量/道次」被静默置 0
        boolean isTrack = category == null || "径赛".equals(category);
        // 趣味运动会、球类 复用田赛逻辑（不占道次、并行分组）
        boolean isFun = "趣味运动会".equals(category) || "球类".equals(category);
        // 场地容量优先；未给时径赛回退「每批组数」或 8 道，田赛/趣味固定 0
        Integer laneCount = isTrack
                ? (capacity != null && capacity > 0 ? capacity : (concurrency != null ? concurrency : 8))
                : 0;

        Event.EventBuilder b = Event.builder()
                .name(name).code(code)
                .category(category)
                .team(teamMembers != null && teamMembers > 1)
                .teamMembers(teamMembers)
                .concurrency(concurrency)
                .perBatchMinutes(perBatch)
                .defaultVenueCode(venueCode)
                .defaultVenue(defaultVenue)
                .genderLimit(gender)
                .maxParticipants(maxParticipants)
                .maxPerHeat(need != null && need > 0 ? need : (isTrack ? (concurrency != null && concurrency > 0 ? concurrency : 8) : 1))
                .reportedHeadcount(parseIntSafe(v.get("reportedHeadcount"), null))
                .laneCount(laneCount)
                .defaultLanes(laneCount)
                .isEnabled(true).sortOrder(0);
        // 项目类型留空时不覆盖 track/funSports 的实体默认值，避免产生无法编排的事件
        if (category != null) {
            b.track(isTrack).funSports(isFun);
            // 趣味运动会/球类 若被安排在跑道场地(type=track)，则须与真正径赛错开(occupiesTrack)，
            // 避免跑道被径赛与趣味项目同时占用（用户「趣味运动会占用跑道则错开」规则）
            if (isFun && venueCode != null) {
                boolean occ = venueRepository.findByCode(venueCode)
                        .map(ven -> "track".equalsIgnoreCase(ven.getType()))
                        .orElse(false);
                b.occupiesTrack(occ);
            }
        }
        Event event = b.build();
        if (reviveIfDeleted(code, event) == null) eventRepository.save(event);
    }

    public void processHeadcountRow(Map<String, String> v) {
        String code = trimToNull(v.get("eventCode"));
        if (code == null) throw new RuntimeException("人数统计行缺少项目编码");
        Event e = eventRepository.findByCode(code)
                .orElseThrow(() -> new RuntimeException("项目编码不存在: " + code));
        Integer need = parseIntSafe(v.get("maxPerHeat"), null);
        Integer reported = parseIntSafe(v.get("reportedHeadcount"), null);
        if (need != null && need > 0) e.setMaxPerHeat(need);
        if (reported != null && reported >= 0) e.setReportedHeadcount(reported);
        eventRepository.save(e);
    }
}

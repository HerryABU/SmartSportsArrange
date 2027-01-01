package com.sports.service.arrange;

import com.sports.entity.arrange.ArrangementReservation;
import com.sports.entity.event.Event;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.arrange.ArrangementReservationRepository;
import com.sports.repository.event.EventRepository;
import com.sports.service.arrange.alloc.ArrangementAllocator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sports.service.arrange.ArrangementService.ROUND_FINAL;

/**
 * 编排域·预留模拟空位服务（项目级）。
 *
 * <p>负责空位的查询/新增/删除、按组次批量预留（道次不足自动顺延到下一组次），
 * 以及把预留空位合并进组次视图（含「仅预留、无真实编排」的合成组次）。</p>
 */
@Slf4j
@Service
@Transactional
public class ArrangementReservationService {

    private final EventRepository eventRepository;
    private final ArrangementRepository arrangementRepository;
    private final ArrangementReservationRepository arrangementReservationRepository;

    public ArrangementReservationService(EventRepository eventRepository,
                                         ArrangementRepository arrangementRepository,
                                         ArrangementReservationRepository arrangementReservationRepository) {
        this.eventRepository = eventRepository;
        this.arrangementRepository = arrangementRepository;
        this.arrangementReservationRepository = arrangementReservationRepository;
    }

    // ==================== 预留模拟空位（项目级编排） ====================

    /** 查询某项目全部预留空位 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listReservations(Long eventId) {
        return arrangementReservationRepository.findByEventId(eventId).stream()
                .sorted(Comparator.comparing(ArrangementReservation::getRound)
                        .thenComparing(r -> r.getGrade() == null ? "" : r.getGrade())
                        .thenComparing(r -> r.getHeat() == null ? 0 : r.getHeat())
                        .thenComparing(r -> r.getLane() == null ? 0 : r.getLane()))
                .map(this::reservationToMap)
                .collect(Collectors.toList());
    }

    /** 新增单个预留空位 */
    public Map<String, Object> addReservation(Long eventId, Map<String, Object> body) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        ArrangementReservation r = ArrangementReservation.builder()
                .event(event)
                .grade(str(body, "grade"))
                .gender(str(body, "gender"))
                .round(str(body, "round") != null ? str(body, "round") : ROUND_FINAL)
                .heat(intOrNull(body, "heat"))
                .lane(intOrNull(body, "lane"))
                .scheduledTime(parseTime(body.get("scheduledTime")))
                .kind(str(body, "kind") != null ? str(body, "kind") : "reserved")
                .note(str(body, "note"))
                .build();
        return reservationToMap(arrangementReservationRepository.save(r));
    }

    public void deleteReservation(Long id) {
        arrangementReservationRepository.deleteById(id);
    }

    /** 便捷预留：为某组次自动预留 count 个空道（道次不足则顺延到下一组次） */
    public Map<String, Object> reserveSlots(Long eventId, Map<String, Object> body) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        String grade = str(body, "grade");
        String gender = str(body, "gender");
        String round = str(body, "round") != null ? str(body, "round") : ROUND_FINAL;
        Integer heat = intOrNull(body, "heat");
        Integer cntObj = intOrNull(body, "count");
        int count = cntObj != null && cntObj > 0 ? cntObj : 1;
        LocalDateTime time = parseTime(body.get("scheduledTime"));
        String note = str(body, "note");

        int lanes = ArrangementAllocator.resolveLanes(event);
        List<Map<String, Object>> created = new ArrayList<>();
        int remaining = count;
        int h = heat != null && heat > 0 ? heat : 1;
        int guard = 0;
        while (remaining > 0 && guard++ < 200) {
            final int curHeat = h;
            Set<Integer> occupied = new HashSet<>();
            arrangementRepository.findByEventIdAndRound(eventId, round).stream()
                    .filter(a -> (grade == null || grade.equals(a.getGrade()))
                            && (gender == null || gender.equals(a.getGender()))
                            && Objects.equals(a.getHeat(), curHeat))
                    .forEach(a -> { if (a.getLane() != null) occupied.add(a.getLane()); });
            arrangementReservationRepository.findByEventIdAndRound(eventId, round).stream()
                    .filter(r -> Objects.equals(r.getHeat(), curHeat)
                            && (grade == null || grade.equals(r.getGrade()))
                            && (gender == null || gender.equals(r.getGender())))
                    .forEach(r -> { if (r.getLane() != null) occupied.add(r.getLane()); });
            for (int lane = 1; lane <= lanes && remaining > 0; lane++) {
                if (occupied.contains(lane)) continue;
                ArrangementReservation saved = arrangementReservationRepository.save(
                        ArrangementReservation.builder()
                                .event(event).grade(grade).gender(gender).round(round)
                                .heat(h).lane(lane)
                                .scheduledTime(time).kind("reserved").note(note)
                                .build());
                created.add(reservationToMap(saved));
                remaining--;
            }
            h++;
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("created", created.size());
        res.put("reservations", created);
        return res;
    }

    private Map<String, Object> reservationToMap(ArrangementReservation r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("eventId", r.getEvent() != null ? r.getEvent().getId() : null);
        m.put("grade", r.getGrade());
        m.put("gender", r.getGender());
        m.put("round", r.getRound());
        m.put("heat", r.getHeat());
        m.put("lane", r.getLane());
        m.put("scheduledTime", r.getScheduledTime() != null ? r.getScheduledTime().toString() : null);
        m.put("kind", r.getKind());
        m.put("note", r.getNote());
        return m;
    }

    /** 把某赛次的预留空位合并进组次视图（含「仅预留、无真实编排」的合成组次） */
    public void attachReservationsToHeats(List<Map<String, Object>> heatDetails, Long eventId, String round) {
        List<ArrangementReservation> resv = arrangementReservationRepository.findByEventIdAndRound(eventId, round);
        if (resv.isEmpty()) return;
        Map<String, Map<String, Object>> idx = new LinkedHashMap<>();
        for (Map<String, Object> h : heatDetails) {
            idx.put(String.valueOf(h.get("grade")) + "|" + h.get("heat"), h);
        }
        for (ArrangementReservation r : resv) {
            String key = (r.getGrade() == null ? "" : r.getGrade()) + "|" + r.getHeat();
            Map<String, Object> h = idx.get(key);
            if (h == null) {
                h = laneBrief(r.getHeat() == null ? 1 : r.getHeat(), r.getGrade(), new ArrayList<>());
                heatDetails.add(h);
                idx.put(key, h);
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> lanes = (List<Map<String, Object>>) h.get("lanes");
            boolean occupied = lanes.stream().anyMatch(l -> Objects.equals(l.get("lane"), r.getLane()));
            if (!occupied) {
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("lane", r.getLane());
                cell.put("reserved", true);
                cell.put("reservationId", r.getId());
                cell.put("scheduledTime", r.getScheduledTime() != null ? r.getScheduledTime().toString() : null);
                cell.put("note", r.getNote());
                lanes.add(cell);
                lanes.sort(Comparator.comparingInt(l -> l.get("lane") instanceof Number n ? n.intValue() : 999));
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rlist = (List<Map<String, Object>>) h.computeIfAbsent("reservations", k -> new ArrayList<>());
            rlist.add(reservationToMap(r));
            h.put("reservationCount", rlist.size());
        }
    }

    /** 清空某项目的预留空位（清空编排时调用） */
    public void deleteByEventId(Long eventId) {
        arrangementReservationRepository.deleteByEventId(eventId);
    }

    private static Map<String, Object> laneBrief(int heat, String grade, List<Map<String, Object>> lanesInHeat) {
        Map<String, Object> heatInfo = new LinkedHashMap<>();
        heatInfo.put("heat", heat);
        heatInfo.put("grade", grade);
        heatInfo.put("lanes", lanesInHeat);
        return heatInfo;
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static Integer intOrNull(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        if (v instanceof Number n) return n.intValue();
        if (v == null) return null;
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static LocalDateTime parseTime(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try {
            return LocalDateTime.parse(s.replace(' ', 'T'));
        } catch (Exception ignore) {
            // ignore
        }
        try {
            return java.time.LocalDate.parse(s).atStartOfDay();
        } catch (Exception ignore) {
            return null;
        }
    }
}

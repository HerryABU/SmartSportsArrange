package com.sports.dto.schedule;

import java.util.Map;

/**
 * 赛程总表单行视图对象（替代行级 {@code Map<String, Object>}）。
 *
 * <p>字段名与 {@code ScheduleQueryExportComponent.buildResultMap()} 的逐项输出完全一致。</p>
 */
public record ScheduleItemVo(
        Long id,
        Long eventId,
        String eventName,
        String eventCode,
        String category,
        String genderLimit,
        Boolean isTrack,
        Integer laneCount,
        Integer concurrency,
        Boolean isTeam,
        Integer teamSize,
        Integer day,
        String scheduleDate,
        String grade,
        String timeSlot,
        String startTime,
        String endTime,
        String venue,
        Integer sortOrder,
        Integer durationMinutes,
        String round,
        String roundLabel,
        String remark
) {
    @SuppressWarnings("unchecked")
    public static ScheduleItemVo from(Map<String, Object> m) {
        return new ScheduleItemVo(
                asLong(m.get("id")),
                asLong(m.get("eventId")),
                asStr(m.get("eventName")),
                asStr(m.get("eventCode")),
                asStr(m.get("category")),
                asStr(m.get("genderLimit")),
                (Boolean) m.get("isTrack"),
                asInt(m.get("laneCount")),
                asInt(m.get("concurrency")),
                (Boolean) m.get("isTeam"),
                asInt(m.get("teamSize")),
                asInt(m.get("day")),
                asStr(m.get("scheduleDate")),
                asStr(m.get("grade")),
                asStr(m.get("timeSlot")),
                asStr(m.get("startTime")),
                asStr(m.get("endTime")),
                asStr(m.get("venue")),
                asInt(m.get("sortOrder")),
                asInt(m.get("durationMinutes")),
                asStr(m.get("round")),
                asStr(m.get("roundLabel")),
                asStr(m.get("remark"))
        );
    }

    static Long asLong(Object o) {
        return o instanceof Number n ? n.longValue() : (o == null ? null : Long.valueOf(o.toString()));
    }

    static Integer asInt(Object o) {
        return o instanceof Number n ? n.intValue() : (o == null ? null : Integer.valueOf(o.toString()));
    }

    static String asStr(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}

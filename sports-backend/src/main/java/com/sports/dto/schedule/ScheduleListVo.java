package com.sports.dto.schedule;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 赛程总表查询响应（替代顶层 {@code Map<String, Object>}）。
 *
 * <p>保留 {@code items / total / days / byDay} 四个前端约定字段，并提供按天索引的强类型视图。</p>
 */
public record ScheduleListVo(
        List<ScheduleItemVo> items,
        int total,
        int days,
        Map<Integer, List<ScheduleItemVo>> byDay
) {
    @SuppressWarnings("unchecked")
    public static ScheduleListVo from(Map<String, Object> m) {
        List<ScheduleItemVo> items = ((List<Map<String, Object>>) m.getOrDefault("items", List.of()))
                .stream().map(ScheduleItemVo::from).collect(Collectors.toList());
        Map<Integer, List<ScheduleItemVo>> byDay = items.stream()
                .collect(Collectors.groupingBy(i -> i.day() == null ? 0 : i.day(),
                        TreeMap::new, Collectors.toList()));
        return new ScheduleListVo(items, items.size(),
                items.stream().mapToInt(i -> i.day() == null ? 0 : i.day()).max().orElse(0),
                new LinkedHashMap<>(byDay));
    }
}

package com.sports.dto.arrange;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 项目编排结果查询响应（替代 {@code ArrangementService.getArrangement} 的顶层 Map）。
 *
 * <p>顶层字段 {@code eventId / eventName / rounds / heats / version / statistics / activeRound}
 * 与旧 Map 输出逐项一致；{@code rounds} 由 {@link ArrangementRoundVo} 强类型承载。</p>
 */
public record ArrangementViewVo(
        Long eventId,
        String eventName,
        List<ArrangementRoundVo> rounds,
        List<Map<String, Object>> heats,
        Integer version,
        Map<String, Object> statistics,
        String activeRound
) {
    @SuppressWarnings("unchecked")
    public static ArrangementViewVo from(Map<String, Object> m) {
        List<ArrangementRoundVo> rounds = new ArrayList<>();
        for (Map<String, Object> r : (List<Map<String, Object>>) m.getOrDefault("rounds", List.of())) {
            rounds.add(new ArrangementRoundVo(
                    (String) r.get("round"),
                    (List<Map<String, Object>>) r.getOrDefault("heats", List.of()),
                    (Integer) r.get("version"),
                    (Map<String, Object>) r.get("statistics")
            ));
        }
        return new ArrangementViewVo(
                (Long) m.get("eventId"),
                (String) m.get("eventName"),
                rounds,
                (List<Map<String, Object>>) m.getOrDefault("heats", List.of()),
                (Integer) m.get("version"),
                (Map<String, Object>) m.get("statistics"),
                (String) m.get("activeRound")
        );
    }
}

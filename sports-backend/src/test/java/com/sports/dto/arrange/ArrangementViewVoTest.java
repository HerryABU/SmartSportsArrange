package com.sports.dto.arrange;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 编排视图 VO 与旧顶层 Map 的字段形状一致性。 */
class ArrangementViewVoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fromPreservesLegacyTopLevelAndRoundShape() {
        Map<String, Object> lane = new LinkedHashMap<>();
        lane.put("lane", 1);
        lane.put("athleteId", 10L);
        Map<String, Object> round = new LinkedHashMap<>();
        round.put("round", "final");
        round.put("heats", List.of(Map.of("heat", 1, "grade", "高一", "lanes", List.of(lane))));
        round.put("version", 2);
        round.put("statistics", Map.of("totalAthletes", 1, "totalHeats", 1));

        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("eventId", 22L);
        legacy.put("eventName", "100米");
        legacy.put("rounds", List.of(round));
        legacy.put("heats", (List<?>) round.get("heats"));
        legacy.put("version", 2);
        legacy.put("statistics", round.get("statistics"));
        legacy.put("activeRound", "final");

        ArrangementViewVo vo = ArrangementViewVo.from(legacy);
        JsonNode json = MAPPER.valueToTree(vo);

        assertEquals(legacy.size(), json.size());
        assertEquals(22, json.get("eventId").asInt());
        assertEquals("100米", json.get("eventName").asText());
        assertEquals("final", json.get("activeRound").asText());
        assertEquals(2, json.get("version").asInt());
        assertEquals(1, json.get("rounds").size());
        assertEquals("final", json.get("rounds").get(0).get("round").asText());
        assertEquals(1, json.get("heats").size());
        assertEquals(1, json.get("statistics").get("totalAthletes").asInt());
    }
}

package com.sports.dto.schedule;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 赛程总表 VO 与旧 Map 输出的字段形状一致性。 */
class ScheduleVoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fromPreservesItemAndListShape() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 1L);
        row.put("eventId", 2L);
        row.put("eventName", "100米");
        row.put("eventCode", "T100");
        row.put("category", "track");
        row.put("genderLimit", "M");
        row.put("isTrack", true);
        row.put("laneCount", 8);
        row.put("concurrency", 1);
        row.put("isTeam", false);
        row.put("teamSize", 0);
        row.put("day", 1);
        row.put("scheduleDate", "2027-04-01");
        row.put("grade", "高一");
        row.put("timeSlot", "上午");
        row.put("startTime", "08:00");
        row.put("endTime", "09:30");
        row.put("venue", "田径场");
        row.put("sortOrder", 1);
        row.put("durationMinutes", 90);
        row.put("round", "final");
        row.put("roundLabel", "决赛");
        row.put("remark", "");

        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("items", List.of(row));
        legacy.put("total", 1);
        legacy.put("days", 1);
        Map<Integer, List<Map<String, Object>>> byDay = new LinkedHashMap<>();
        byDay.put(1, List.of(row));
        legacy.put("byDay", byDay);

        ScheduleListVo vo = ScheduleListVo.from(legacy);
        JsonNode json = MAPPER.valueToTree(vo);

        assertEquals(1, json.get("total").asInt());
        assertEquals(1, json.get("days").asInt());
        JsonNode item = json.get("items").get(0);
        assertEquals(row.size(), item.size());
        assertEquals("100米", item.get("eventName").asText());
        assertEquals("决赛", item.get("roundLabel").asText());
        assertTrue(item.get("isTrack").asBoolean());
        assertEquals(1, json.get("byDay").get("1").size());
    }
}

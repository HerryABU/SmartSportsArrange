package com.sports.dto.result;

import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.entity.result.Result;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 成绩 VO 与旧扁平 Map 的 JSON 契约一致性。 */
class ResultVoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fromPreservesAllLegacyVoFields() {
        ClassInfo clazz = new ClassInfo();
        clazz.setName("高三1班");
        Athlete athlete = new Athlete();
        athlete.setId(11L);
        athlete.setName("张三");
        athlete.setNumber("G1-01");
        athlete.setGrade("高三");
        athlete.setClassInfo(clazz);
        Event event = new Event();
        event.setId(22L);
        LocalDateTime now = LocalDateTime.of(2027, 1, 1, 10, 0);

        Result r = new Result();
        r.setId(33L);
        r.setEvent(event);
        r.setAthlete(athlete);
        r.setRound("final");
        r.setHeat(1);
        r.setLane(4);
        r.setRawTime("12.35");
        r.setTimeSeconds(12.35);
        r.setHeatRank(1);
        r.setTotalRank(2);
        r.setScore(7.0);
        r.setStatus("valid");
        r.setRemark("PB");
        r.setEnteredAt(now);

        ResultVo vo = ResultVo.from(r);
        JsonNode json = MAPPER.valueToTree(vo);

        Set<String> expected = Set.of(
                "id", "eventId", "athleteId", "athleteName", "number", "className", "grade",
                "round", "heat", "lane", "laneNumber", "rawTime", "timeSeconds", "heatRank",
                "rank", "totalRank", "score", "points", "status", "remark", "enteredAt");
        Set<String> actual = new HashSet<>();
        actual.addAll(json.propertyNames());
        assertEquals(expected, actual);

        assertEquals(33, json.get("id").asInt());
        assertEquals(22, json.get("eventId").asInt());
        assertEquals("高三1班", json.get("className").asText());
        assertEquals(4, json.get("laneNumber").asInt());
        assertEquals(2, json.get("rank").asInt());
        assertEquals(7.0, json.get("points").asDouble(), 1e-9);
        assertEquals("PB", json.get("remark").asText());
    }
}

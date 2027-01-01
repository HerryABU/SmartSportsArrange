package com.sports.service.excel.importing.rows;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.registration.Registration;
import com.sports.entity.result.Result;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.service.result.ResultService;

import java.util.List;
import java.util.Map;

import static com.sports.service.excel.importing.support.ExcelParseUtils.*;

/**
 * 成绩与报名行处理器（score、registration）。
 *
 * <p>从 {@code ExcelService} 拆出的行处理器组；分发入口仍在 {@code ExcelService.processRow}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScoreRowsProcessor {

    private final ResultRepository resultRepository;
    private final RegistrationRepository registrationRepository;
    private final EventRepository eventRepository;
    private final AthleteRepository athleteRepository;
    private final ArrangementRepository arrangementRepository;

    public void processScoreRow(Map<String, String> v) {
        String eventCode = v.get("eventCode");
        Event event = eventCode != null ? eventRepository.findByCode(eventCode)
                .orElseThrow(() -> new RuntimeException("项目编码不存在: " + eventCode)) : null;

        String athleteNumber = v.get("athleteNumber");
        Athlete athlete = null;
        if (athleteNumber != null) {
            // 与独立成绩导入（ScoreDataListener）对齐：号码布 或 学号 都能匹配，
            // 否则号码簿未生成时「按学号导出再回导」会整体失败（模板说明允许填学号）。
            athlete = athleteRepository.findByNumber(athleteNumber)
                    .or(() -> athleteRepository.findByStudentId(athleteNumber))
                    .orElseThrow(() -> new RuntimeException(
                            "号码布/学号 '" + athleteNumber + "' 不存在（该列可填号码布编号或学号）"));
        }

        if (event == null || athlete == null) throw new RuntimeException("缺少项目或运动员信息");

        // 与独立成绩导入（ScoreDataListener）保持一致的归一/严密性：识别 DNF/DNS/DSQ 非完赛标记，
        // 其余走时间解析（空白留空待补录，畸形时间静默为 null 与既有行为一致）。
        String nonFinishStatus = ResultService.normalizeNonFinishStatus(v.get("rawTime"));
        Double timeSeconds = nonFinishStatus != null ? null : parseTimeToSeconds(v.get("rawTime"));

        Integer heat = parseIntSafe(v.get("heat"));
        Integer lane = parseIntSafe(v.get("lane"));
        if (heat == null || lane == null) {
            Optional<Arrangement> arr = arrangementRepository.findByEventIdAndAthleteId(event.getId(), athlete.getId());
            if (arr.isPresent()) { heat = arr.get().getHeat(); lane = arr.get().getLane(); }
        }

        // U17：成绩导入幂等 upsert——已存在 (项目,运动员,赛次=final) 成绩则就地更新，
        // 不再整行抛「已有成绩记录」失败（支持重复导入 / 修正录入）。成绩一致时幂等跳过。
        String round = "final";
        Optional<Result> existing = resultRepository.findByEventIdAndAthleteId(event.getId(), athlete.getId());
        Result result;
        if (existing.isPresent()) {
            Result ex = existing.get();
            String exRaw = ex.getRawTime() != null ? ex.getRawTime().trim() : "";
            String inRaw = v.get("rawTime") != null ? v.get("rawTime").trim() : "";
            if (exRaw.equals(inRaw) && !inRaw.isEmpty()) {
                return; // 成绩一致，幂等跳过
            }
            ex.setHeat(heat);
            ex.setLane(lane);
            ex.setRawTime(v.get("rawTime"));
            ex.setTimeSeconds(timeSeconds);
            ex.setStatus(nonFinishStatus != null ? nonFinishStatus : "valid");
            ex.setRemark(v.get("remark"));
            ex.setIsRecord(isRecordRemark(v.get("remark")));
            if (v.get("windSpeed") != null) {
                try { ex.setWindSpeed(Double.parseDouble(v.get("windSpeed"))); }
                catch (NumberFormatException ignored) {}
            }
            ex.setUpdatedAt(LocalDateTime.now());
            result = ex;
        } else {
            result = Result.builder()
                    .event(event).athlete(athlete).round(round).heat(heat).lane(lane)
                    .rawTime(v.get("rawTime"))
                    .timeSeconds(timeSeconds)
                    .status(nonFinishStatus != null ? nonFinishStatus : "valid")
                    .remark(v.get("remark"))
                    .isRecord(isRecordRemark(v.get("remark")))
                    .enteredAt(LocalDateTime.now())
                    .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
            if (v.get("windSpeed") != null) {
                try { result.setWindSpeed(Double.parseDouble(v.get("windSpeed"))); }
                catch (NumberFormatException ignored) {}
            }
        }

        resultRepository.save(result);
    }

    public static boolean isRecordRemark(String remark) {
        if (remark == null || remark.isBlank()) return false;
        String r = remark.trim().toLowerCase();
        return r.contains("破纪录") || r.contains("破记录")
                || r.contains("新纪录") || r.contains("新记录")
                || r.contains("纪录") || r.contains("记录")
                || r.contains("record");
    }

    public void processRegistrationRow(Map<String, String> v) {
        String eventCode = v.get("eventCode");
        Event event = eventCode != null ? eventRepository.findByCode(eventCode)
                .orElseThrow(() -> new RuntimeException("项目编码不存在: " + eventCode)) : null;

        String athleteNumber = v.get("athleteNumber");
        Athlete athlete = null;
        if (athleteNumber != null) {
            // 与独立成绩导入（ScoreDataListener）对齐：号码布 或 学号 都能匹配，
            // 否则号码簿未生成时「按学号导出再回导」会整体失败（模板说明允许填学号）。
            athlete = athleteRepository.findByNumber(athleteNumber)
                    .or(() -> athleteRepository.findByStudentId(athleteNumber))
                    .orElseThrow(() -> new RuntimeException(
                            "号码布/学号 '" + athleteNumber + "' 不存在（该列可填号码布编号或学号）"));
        }

        if (event == null || athlete == null) throw new RuntimeException("缺少项目或运动员信息");

        if (registrationRepository.existsByAthleteIdAndEventId(athlete.getId(), event.getId()))
            throw new RuntimeException("该运动员已报名此项目");

        Registration reg = Registration.builder()
                .athlete(athlete).event(event).status("approved")
                .registrationTime(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
        registrationRepository.save(reg);
    }
}

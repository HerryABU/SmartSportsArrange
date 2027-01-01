package com.sports.service.excel.importing;

import com.alibaba.excel.EasyExcel;
import com.sports.dto.excel.AthleteDataListener;
import com.sports.dto.excel.AthleteExcelModel;
import com.sports.dto.excel.ScoreDataListener;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.registration.Registration;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.sports.service.excel.importing.support.ExcelParseUtils.*;

/**
 * 旧版整表直接导入（兼容历史接口）：运动员表 / 成绩表 / 报名表。
 * 读取骨架与逐行落库收敛于此；带列映射的新管线见 {@code ExcelService#importWithMapping}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelLegacyImportService {

    private final AthleteRepository athleteRepository;
    private final RegistrationRepository registrationRepository;
    private final ResultRepository resultRepository;
    private final EventRepository eventRepository;
    private final ClassInfoRepository classInfoRepository;
    private final ArrangementRepository arrangementRepository;

    public Map<String, Object> importAthletes(MultipartFile file) {
        log.info("Excel导入运动员: {}", file.getOriginalFilename());
        List<Athlete> athletes = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        try (InputStream in = file.getInputStream()) {
            AthleteDataListener listener = new AthleteDataListener(classInfoRepository, athletes, errors);
            EasyExcel.read(in, AthleteExcelModel.class, listener).sheet().doRead();
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }
        for (Athlete a : athletes) {
            try {
                if (a.getNumber() != null && athleteRepository.findByNumber(a.getNumber()).isPresent()) {
                    errors.add(Map.of("message", "号码簿已存在: " + a.getNumber()));
                    continue;
                }
                athleteRepository.save(a);
            } catch (Exception e) {
                errors.add(Map.of("message", e.getMessage()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", athletes.size() + errors.size());
        result.put("success", athletes.size());
        result.put("failed", errors.size());
        result.put("errors", errors);
        return result;
    }

    public Map<String, Object> importScores(MultipartFile file) {
        log.info("Excel导入成绩: {}", file.getOriginalFilename());
        try (InputStream in = file.getInputStream()) {
            ScoreDataListener listener = new ScoreDataListener(
                    resultRepository, eventRepository, athleteRepository, arrangementRepository);
            // U13：读取全部 Sheet——支持「每个项目一个 Sheet」的成绩表，同时兼容单 Sheet。
            // 表头驱动（2026-09-27）：无模型类 + headRowNumber(0)，单元格全按 String 读，
            // 由 ScoreDataListener 按列别名（ExcelColumnMapping）定位——任意列序、多余列（年级/班级）、
            // 「高一」等文本值都不会再触发 Integer 转换异常炸掉整次导入；无表头时退回旧固定列序。
            EasyExcel.read(in).headRowNumber(0).registerReadListener(listener).doReadAll();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("total", listener.getSuccessCount() + listener.getErrorCount());
            result.put("success", listener.getSuccessCount());
            result.put("failed", listener.getErrorCount());
            result.put("errors", listener.getErrors());
            // B02/U13：说明/汇总行单独计数，不再混入 failed
            // （模板自带的「填写说明」Sheet 曾被当成数据，产生一整片假错误）
            result.put("skipped", listener.getSkipped());
            result.put("skippedCount", listener.getSkipped().size());
            return result;
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }
    }

    public Map<String, Object> importRegistrations(MultipartFile file) {
        log.info("Excel导入报名: {}", file.getOriginalFilename());
        int success = 0;
        int skipped = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        try (InputStream in = file.getInputStream()) {
            // 表头 + 数据一起读（headRowNumber(0)），按表头定位「团队标识号」列；
            // 项目编码 / 运动员号码仍按位置 0/1 兼容旧模板（无团队标识号列时 teamTag 取 null）。
            List<Map<Integer, String>> all = EasyExcel.read(in).sheet().headRowNumber(0).doReadSync();
            if (all.isEmpty()) return buildImportResult(success, skipped, errors);
            Map<Integer, String> header = all.get(0);
            int teamTagCol = -1;
            for (Map.Entry<Integer, String> e : header.entrySet()) {
                if (e.getValue() == null) continue;
                final String hv = e.getValue().trim();
                if (ExcelColumnMapping.COLUMN_ALIASES.getOrDefault("teamTag", List.of()).stream()
                        .anyMatch(a -> a.equalsIgnoreCase(hv))) {
                    teamTagCol = e.getKey();
                    break;
                }
            }
            for (int i = 1; i < all.size(); i++) {
                Map<Integer, String> row = all.get(i);
                try {
                    String eventCode = row.getOrDefault(0, "");
                    String athleteNumber = row.getOrDefault(1, "");
                    Event event = eventRepository.findByCode(eventCode.trim())
                            .orElseThrow(() -> new RuntimeException("项目编码不存在: " + eventCode));
                    Athlete athlete = athleteRepository.findByNumber(athleteNumber.trim())
                            .orElseThrow(() -> new RuntimeException("号码簿不存在: " + athleteNumber));
                    String teamTag = teamTagCol >= 0 ? trimToNull(row.get(teamTagCol)) : null;
                    boolean dup = Boolean.TRUE.equals(event.getTeam())
                            ? registrationRepository.existsByAthleteIdAndEventIdAndTeamTag(athlete.getId(), event.getId(), teamTag)
                            : registrationRepository.existsByAthleteIdAndEventId(athlete.getId(), event.getId());
                    // 每班人数限制：项目自带 maxPerClass 优先（未设定则不限制）
                    if (event.getMaxPerClass() != null && event.getMaxPerClass() > 0
                            && athlete.getClassInfo() != null) {
                        long classCnt = registrationRepository.countByClassAndEvent(
                                athlete.getClassInfo().getId(), event.getId());
                        if (classCnt >= event.getMaxPerClass()) {
                            Map<String, Object> e2 = new LinkedHashMap<>();
                            e2.put("row", i + 1);
                            e2.put("message", "项目「" + event.getName() + "」本班已达每班人数限制("
                                    + event.getMaxPerClass() + "人)");
                            errors.add(e2);
                            continue;
                        }
                    }
                    if (!dup) {
                        Registration reg = Registration.builder()
                                .athlete(athlete).event(event).status("approved")
                                .team(Boolean.TRUE.equals(event.getTeam())).teamTag(teamTag)
                                .registrationTime(LocalDateTime.now())
                                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
                        registrationRepository.save(reg);
                        success++;
                    } else {
                        skipped++;
                    }
                } catch (Exception e) {
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("row", i + 1);
                    err.put("message", e.getMessage());
                    errors.add(err);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }
        return buildImportResult(success, skipped, errors);
    }
}

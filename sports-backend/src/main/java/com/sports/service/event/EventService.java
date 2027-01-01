package com.sports.service.event;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import com.sports.entity.event.Event;
import com.sports.common.util.QualifyPolicy;
import com.sports.repository.event.EventRepository;
import com.sports.repository.registration.RegistrationRepository;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import com.sports.common.util.FileEncoding;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class EventService {

    private final EventRepository eventRepository;
    /**
     * 报名仓储：只用于两件事——① 列表回填「已审核报名人数」（前端折算基数要显示实际人数）；
     * ② 双向折算时按所选基数（实际报名人数）换算。都不改报名本身。
     */
    private final RegistrationRepository registrationRepository;
    private final EventPresetService presetService;
    private final EventImportExportService importExportService;

    /** 仅用于「部分更新」的字段合并；忽略未知属性，避免前端多传键导致 400 */
    private final ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** 查询所有启用的项目 */
    @Transactional(readOnly = true)
    public List<Event> list() {
        return fillApprovedCounts(eventRepository.findByIsEnabledTrueOrderBySortOrderAsc());
    }

    /** 查询启用的项目，支持筛选 */
    @Transactional(readOnly = true)
    public List<Event> list(String grade, String gender, String eventType) {
        List<Event> all = eventRepository.findByIsEnabledTrueOrderBySortOrderAsc();
        List<Event> filtered = all.stream()
                .filter(e -> isGradeVisible(e.getGradeGroup(), grade))
                .filter(e -> gender == null || gender.isBlank() || gender.equals(e.getGenderLimit()))
                .filter(e -> eventType == null || eventType.isBlank() || eventType.equals(e.getCategory()))
                .toList();
        return fillApprovedCounts(filtered);
    }

    /**
     * 回填「已审核报名人数」（{@code Event.approvedCount}，派生值不入库）。
     *
     * <p><b>为什么要在项目列表里带上它：</b>「筛选后百分比 ↔ 筛选后人数」是双向折算，比例转人数必须
     * 有分母。分母有两种——<b>最大报名人数</b>（配置上限）与<b>实际报名人数</b>；两者不等时算出的名额
     * 不同。用户口径是「实际 = 最大则一样；实际 &lt; 最大时由用户选择」，所以两个数都必须摆在表里。</p>
     *
     * <p>用一次分组查询而不是逐项目 count：列表一页就有几十个项目。</p>
     */
    private List<Event> fillApprovedCounts(List<Event> events) {
        if (events == null || events.isEmpty()) {
            return events;
        }
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : registrationRepository.countApprovedGroupByEvent()) {
            if (row != null && row.length >= 2 && row[0] != null) {
                counts.put(((Number) row[0]).longValue(),
                        row[1] == null ? 0L : ((Number) row[1]).longValue());
            }
        }
        for (Event e : events) {
            e.setApprovedCount(counts.getOrDefault(e.getId(), 0L));
        }
        return events;
    }

    /**
     * 年级组可见性：项目年级组为空 / "all" / 空白 表示「全年级」，对任何年级筛选均可见；
     * 否则按逗号多值匹配。配合前端「全年级」显示，使 all/空 与具体年级并列、不被年级筛选剔除。
     */
    private static boolean isGradeVisible(String gradeGroup, String grade) {
        if (grade == null || grade.isBlank()) return true;                 // 未筛选年级 → 全部可见
        if (gradeGroup == null || gradeGroup.isBlank()) return true;        // 项目不限年级 → 任何筛选都可见
        if ("all".equalsIgnoreCase(gradeGroup.trim())) return true;         // 显式 all → 全年级
        return containsToken(gradeGroup, grade);
    }

    /**
     * 年级组为逗号分隔的多值串（如 "高一,高二"）。判断其中是否包含某个年级组 token。
     * 用于「年级组多选」后，单值筛选仍能命中多值项目。
     */
    private static boolean containsToken(String csv, String token) {
        if (csv == null || token == null) return false;
        String t = token.trim();
        for (String s : csv.split(",")) {
            if (s.trim().equals(t)) return true;
        }
        return false;
    }

    /** 根据ID查询 */
    @Transactional(readOnly = true)
    public Event getById(Long id) {
        return eventRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("项目不存在: " + id));
    }

    /** 创建项目 */
    public Event create(Event event) {
        if (eventRepository.existsByCode(event.getCode())) {
            throw new IllegalArgumentException("项目编码已存在: " + event.getCode());
        }
        if (event.getDefaultLanes() == null) event.setDefaultLanes(8);
        if (event.getNeedHeats() == null) event.setNeedHeats(true);
        if (event.getMaxPerHeat() == null) event.setMaxPerHeat(8);
        if (event.getIsEnabled() == null) event.setIsEnabled(true);
        if (event.getSortOrder() == null) event.setSortOrder(0);
        if (event.getScoringType() == null) event.setScoringType("global");
        EventFieldSupport.applyEventDefaults(event);
        // 软删行仍占 code 唯一索引（@SQLRestriction 让 existsByCode 看不见），命中则复用原 id 复活。
        Event revived = EventFieldSupport.reviveIfDeleted(eventRepository, event);
        if (revived != null) {
            log.info("[event] 复用软删项目 {}（id={}）重建，避免 code 唯一约束冲突", revived.getName(), revived.getId());
            return revived;
        }
        event.setCreatedAt(LocalDateTime.now());
        event.setUpdatedAt(LocalDateTime.now());
        Event saved = eventRepository.save(event);
        log.info("创建项目成功: {}", saved.getName());
        return saved;
    }

    /** 更新项目 */
    /**
     * 部分更新（PATCH 语义）：<b>仅覆盖请求中显式出现的字段</b>。
     *
     * <p>注意：不能按「非空即覆盖」实现 —— Event 的多数字段带 Java 初始化默认值
     * （track=true、laneCount=8、defaultLanes=8 …），Jackson 把请求反序列化成实体时，
     * 未提交的字段同样会拿到默认值而非 null，导致"只改一个字段"的批量修改误伤其它字段
     * （典型：批量改并发把田赛改成径赛）。故此处用 readerForUpdating 只合并请求中出现的键。</p>
     */
    public Event update(Long id, Map<String, Object> body) {
        Event existing = getById(id);

        // 编码唯一性校验（仅当请求确实改了编码）
        Object codeObj = body.get("code");
        if (codeObj != null) {
            String newCode = String.valueOf(codeObj).trim();
            if (!newCode.isEmpty() && !newCode.equals(existing.getCode())) {
                if (eventRepository.existsByCode(newCode)) {
                    throw new IllegalArgumentException("项目编码已存在: " + newCode);
                }
            }
        }

        Map<String, Object> patch = new LinkedHashMap<>(body);
        patch.remove("id");
        patch.remove("createdAt");
        patch.remove("updatedAt");
        patch.remove("deletedAt");
        // qualifyBaseMode 只是本次折算的基数选择，不是实体字段 → 先摘掉再合并，避免被当成未知属性
        patch.remove("qualifyBaseMode");
        boolean hasCount = patch.containsKey("advanceCount");
        boolean hasPercent = patch.containsKey("advancePercent");
        try {
            objectMapper.updateValue(existing, patch);
        } catch (Exception e) {
            throw new IllegalArgumentException("更新参数解析失败: " + e.getMessage(), e);
        }
        // 双向折算放在合并之后：同一次请求里若还改了「最大报名人数」，用的就是新上限
        applyQualifyPairSync(existing, body, hasCount, hasPercent);

        EventFieldSupport.syncDerivedFields(existing);
        existing.setUpdatedAt(LocalDateTime.now());
        Event saved = eventRepository.save(existing);
        log.info("更新项目成功: {}", saved.getName());
        return saved;
    }

    /**
     * 「筛选后百分比 ↔ 筛选后人数」双向补齐：请求里<b>只填了其中一个</b>时，另一个按所选基数算出来。
     *
     * <p>只在「恰好填了一个」时补。两个都填就以用户为准——用户可能有意让它们不等
     * （例如按最大报名人数折算显示、但真实晋级按实际人数）。</p>
     *
     * <p>基数的两种取值（用户口径：「实际=最大则一样；实际&lt;最大时让用户选择」）：</p>
     * <ul>
     *   <li>{@code qualifyBaseMode=max}（默认）→ 用「最大报名人数」，配置期就能算；</li>
     *   <li>{@code qualifyBaseMode=actual} → 用该项目的「已审核报名人数」；为 0 时如实退回最大值，
     *       绝不静默用一个 0 当分母算出 0 人。</li>
     * </ul>
     *
     * <p>换算逻辑唯一实现在 {@link QualifyPolicy#convert}——前后端与批量修改共用同一套取整规则，
     * 否则同一项目会出现三个不同的名额。</p>
     */
    private void applyQualifyPairSync(Event e, Map<String, Object> body, boolean hasCount, boolean hasPercent) {
        if (hasCount == hasPercent) {
            return;   // 都没填（不涉及）或都填了（以用户为准）→ 不补
        }
        boolean byActual = "actual".equalsIgnoreCase(String.valueOf(body.get("qualifyBaseMode")));
        int base = 0;
        if (byActual && e.getId() != null) {
            base = (int) registrationRepository.countApprovedByEventId(e.getId());
        }
        String baseLabel = "实际报名";
        if (base <= 0) {
            base = e.getMaxParticipants() == null ? 0 : e.getMaxParticipants();
            baseLabel = "最大报名";
        }
        if (base <= 0) {
            // 两个基数都不可用（未报名且未设上限）→ 不猜：留空由用户自己填，前端会显示"无法折算"
            log.info("筛选口径双向折算跳过（无可用的换算基数）: eventId={}, maxParticipants={}",
                    e.getId(), e.getMaxParticipants());
            return;
        }
        QualifyPolicy.Pair pair = QualifyPolicy.convert(base,
                e.getAdvanceCount(), e.getAdvancePercent(),
                hasCount ? QualifyPolicy.Edited.COUNT : QualifyPolicy.Edited.PERCENT);
        if (hasCount) {
            e.setAdvancePercent(pair.percent());
        } else {
            e.setAdvanceCount(pair.count());
        }
        log.info("筛选口径双向折算: eventId={}, 基数={}({}人), 筛选后人数={}, 筛选后百分比={}",
                e.getId(), baseLabel, base, e.getAdvanceCount(), e.getAdvancePercent());
    }

    /** 启用/禁用项目 */
    public Event updateStatus(Long id, Boolean enabled) {
        Event event = getById(id);
        event.setIsEnabled(enabled);
        event.setUpdatedAt(LocalDateTime.now());
        Event saved = eventRepository.save(event);
        log.info("{}项目: {}", enabled ? "启用" : "禁用", saved.getName());
        return saved;
    }

    /** 删除（软删除） */
    public void delete(Long id) {
        Event event = getById(id);
        event.setDeletedAt(LocalDateTime.now());
        eventRepository.save(event);
        log.info("删除项目成功: {}", event.getName());
    }

    // ==================== 批量操作（逐条独立，单条失败不影响其余） ====================

    /** 批量新增：返回成功/失败明细 */
    public Map<String, Object> batchCreate(List<Event> items) {
        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> created = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Event evt = items.get(i);
            String label = evt.getName() != null ? evt.getName() : ("第" + (i + 1) + "条");
            try {
                Event saved = create(evt);
                created.add(saved.getName());
            } catch (Exception e) {
                errors.add(Map.of("index", i + 1, "name", label,
                        "message", e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", items.size());
        result.put("success", created.size());
        result.put("failed", errors.size());
        result.put("created", created);
        result.put("errors", errors);
        log.info("批量新增项目: total={}, success={}, failed={}", items.size(), created.size(), errors.size());
        return result;
    }

    /** 批量部分更新（patch 中出现的字段生效，与单条 update 语义一致） */
    public Map<String, Object> batchUpdate(List<Long> ids, Map<String, Object> patch) {
        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> updated = new ArrayList<>();
        for (Long id : ids) {
            try {
                Event saved = update(id, patch);
                updated.add(saved.getName());
            } catch (Exception e) {
                errors.add(Map.of("id", id, "message",
                        e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", ids.size());
        result.put("success", updated.size());
        result.put("failed", errors.size());
        result.put("updated", updated);
        result.put("errors", errors);
        log.info("批量更新项目: total={}, success={}, failed={}", ids.size(), updated.size(), errors.size());
        return result;
    }

    /** 批量启用/禁用 */
    public Map<String, Object> batchStatus(List<Long> ids, Boolean enabled) {
        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> ok = new ArrayList<>();
        for (Long id : ids) {
            try {
                Event saved = updateStatus(id, enabled);
                ok.add(saved.getName());
            } catch (Exception e) {
                errors.add(Map.of("id", id, "message",
                        e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", ids.size());
        result.put("success", ok.size());
        result.put("failed", errors.size());
        result.put("errors", errors);
        log.info("批量{}项目: total={}, success={}, failed={}", enabled ? "启用" : "禁用", ids.size(), ok.size(), errors.size());
        return result;
    }

    /** 批量删除（软删除） */
    public Map<String, Object> batchDelete(List<Long> ids) {
        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> deleted = new ArrayList<>();
        for (Long id : ids) {
            try {
                Event evt = eventRepository.findById(id).orElseThrow(
                        () -> new IllegalArgumentException("项目不存在: " + id));
                evt.setDeletedAt(LocalDateTime.now());
                eventRepository.save(evt);
                deleted.add(evt.getName());
            } catch (Exception e) {
                errors.add(Map.of("id", id, "message",
                        e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", ids.size());
        result.put("success", deleted.size());
        result.put("failed", errors.size());
        result.put("deleted", deleted);
        result.put("errors", errors);
        log.info("批量删除项目: total={}, success={}, failed={}", ids.size(), deleted.size(), errors.size());
        return result;
    }

    // ==================== 委托：预设 / 导入导出（EventPresetService / EventImportExportService） ====================

    /** 获取预设模板，支持分类过滤 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getPresets(Map<String, Object> categoryFilter) {
        return presetService.getPresets(categoryFilter);
    }

    /** 从预设创建 */
    public Event createFromPreset(Long presetId) {
        return presetService.createFromPreset(presetId);
    }

    /** 导入项目（Excel/CSV） */
    public Map<String, Object> importEvents(MultipartFile file) {
        return importExportService.importEvents(file);
    }

    /** 导出项目 */
    public void exportEvents(HttpServletResponse response) throws IOException {
        importExportService.exportEvents(response);
    }

    /** 项目字段默认值（与导入导出共用同一口径） */
    public static Map<String, Object> eventDefaults() {
        return EventImportExportService.eventDefaults();
    }

    /** 全量项目 JSON 导出 */
    @Transactional(readOnly = true)
    public Map<String, Object> exportEventsJson() {
        return importExportService.exportEventsJson();
    }

    /** JSON 模板 */
    public Map<String, Object> jsonTemplate() {
        return importExportService.jsonTemplate();
    }

    /** JSON 文件导入 */
    public Map<String, Object> importEventsJson(MultipartFile file) {
        return importExportService.importEventsJson(file);
    }
}

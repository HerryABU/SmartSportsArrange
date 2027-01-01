package com.sports.service.event;

import com.sports.entity.event.Event;
import com.sports.repository.event.EventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 项目预设模板服务：内置预设列表查询与按预设创建项目。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class EventPresetService {

    private final EventRepository eventRepository;

    /** 获取预设模板，支持分类过滤 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getPresets(Map<String, Object> categoryFilter) {
        List<Map<String, Object>> all = buildPresets();
        if (categoryFilter != null && categoryFilter.containsKey("category")) {
            String cat = (String) categoryFilter.get("category");
            return all.stream().filter(p -> cat.equals(p.get("category"))).toList();
        }
        return all;
    }

    /** 从预设创建 */
    public Event createFromPreset(Long presetId) {
        List<Map<String, Object>> presets = buildPresets();
        Map<String, Object> preset = presets.stream()
                .filter(p -> p.get("id").equals(presetId))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("预设模板不存在: " + presetId));
        String code = (String) preset.get("code");
        if (eventRepository.existsByCode(code))
            throw new RuntimeException("项目编码已存在: " + code);
        String category = (String) preset.get("category");
        boolean isTrack = !"田赛".equals(category);
        int lanes = (Integer) preset.get("defaultLanes");
        int teamMembers = (Integer) preset.getOrDefault("teamMembers", 0);

        Event event = Event.builder()
                .name((String) preset.get("name")).code(code)
                .category(category)
                .distanceType((String) preset.get("distanceType"))
                .genderLimit((String) preset.get("genderLimit"))
                .track(isTrack)
                .laneCount(isTrack ? Math.max(lanes, 1) : 0)
                .defaultLanes(isTrack ? Math.max(lanes, 1) : 1)
                .team(teamMembers > 0)
                .teamMembers(teamMembers)
                .concurrency(isTrack ? Math.max(lanes, 1) : 1)
                .needHeats(isTrack)
                .maxPerHeat(isTrack ? Math.max(lanes, 1) : 1)
                .advanceCount(8).scoringType("global").isEnabled(true)
                .sortOrder(presetId.intValue())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build();
        Event revived = EventFieldSupport.reviveIfDeleted(eventRepository, event);
        if (revived != null) {
            log.info("[event] 从预设复用软删项目（code={} id={}）", code, revived.getId());
            return revived;
        }
        Event saved = eventRepository.save(event);
        log.info("从预设创建项目成功: {}", saved.getName());
        return saved;
    }

    // -------- presets --------
    private List<Map<String, Object>> buildPresets() {
        return List.of(
                preset(1L, "100米", "100M", "径赛", "短跑", "男子组", 8),
                preset(2L, "100米(女子)", "100F", "径赛", "短跑", "女子组", 8),
                preset(3L, "200米", "200M", "径赛", "短跑", "男子组", 8),
                preset(4L, "200米(女子)", "200F", "径赛", "短跑", "女子组", 8),
                preset(5L, "400米", "400M", "径赛", "中长跑", "男子组", 8),
                preset(6L, "400米(女子)", "400F", "径赛", "中长跑", "女子组", 8),
                preset(7L, "800米", "800M", "径赛", "中长跑", "男子组", 8),
                preset(8L, "800米(女子)", "800F", "径赛", "中长跑", "女子组", 8),
                preset(9L, "1500米", "1500M", "径赛", "长跑", "男子组", 12),
                preset(10L, "1500米(女子)", "1500F", "径赛", "长跑", "女子组", 12),
                preset(11L, "4×100米接力", "4X100M", "径赛", "接力", "男子组", 8, 4),
                preset(12L, "4×100米接力(女子)", "4X100F", "径赛", "接力", "女子组", 8, 4),
                preset(13L, "跳高", "JH_M", "田赛", "跳跃", "男子组", 1),
                preset(14L, "跳高(女子)", "JH_F", "田赛", "跳跃", "女子组", 1),
                preset(15L, "跳远", "TY_M", "田赛", "跳跃", "男子组", 1),
                preset(16L, "跳远(女子)", "TY_F", "田赛", "跳跃", "女子组", 1),
                preset(17L, "铅球", "QQ_M", "田赛", "投掷", "男子组", 1),
                preset(18L, "铅球(女子)", "QQ_F", "田赛", "投掷", "女子组", 1),
                preset(19L, "实心球", "SXQ_M", "田赛", "投掷", "男子组", 1),
                preset(20L, "实心球(女子)", "SXQ_F", "田赛", "投掷", "女子组", 1)
        );
    }

    private Map<String, Object> preset(Long id, String name, String code,
                                        String category, String distanceType,
                                        String genderLimit, int lanes) {
        return preset(id, name, code, category, distanceType, genderLimit, lanes, 0);
    }

    /** teamMembers > 0 表示团体赛（如接力 4 人一队） */
    private Map<String, Object> preset(Long id, String name, String code,
                                        String category, String distanceType,
                                        String genderLimit, int lanes, int teamMembers) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("code", code);
        m.put("category", category);
        m.put("distanceType", distanceType);
        m.put("genderLimit", genderLimit);
        m.put("defaultLanes", lanes);
        m.put("teamMembers", teamMembers);
        return m;
    }
}

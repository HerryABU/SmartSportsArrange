package com.sports.service.excel.importing;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 额外别名库（第二别名库）：业务方实际表头 → 标准字段 的补充映射。
 *
 * <p><b>为什么单独一份，而不是继续往 {@link ExcelColumnMapping} 的主别名表里塞：</b>
 * 主别名表是「标准模板 + 通用同义词」，改动会影响全类型；而各校/各赛事实际下发的工作簿
 * 常有自己的一套列名（如「项目地点代码」「组人数」「批次组数」「批时间」「场地容量」
 * 「项目最大人数」「项目实际人数」）。把这批别名收进独立库：
 * <ul>
 *   <li>不改主别名表，零回归风险；</li>
 *   <li>新增别名只往这里加一行，可独立单测；</li>
 *   <li>匹配顺序：主表精确 → 本库精确 → 主表包含 → 本库包含 → 全局别名（见
 *       {@link ExcelColumnMapping#matchHeaderForType}），保证本库的短列名不会被主表的
 *       短别名（如「项目」）抢走。</li>
 * </ul>
 *
 * <p>字段名必须是目标类型处理器<b>真正读取</b>的键（eventsimple 读
 * eventCode/eventName/maxPerHeat/concurrency/category/defaultVenueCode/defaultVenue/
 * perBatchMinutes/laneCount/gender/maxParticipants/reportedHeadcount）。</p>
 */
public final class ExcelAliasLibrary {

    /** 额外别名库：导入类型 → (实际表头 → 标准字段)。 */
    private static final Map<String, Map<String, String>> EXTRA_ALIASES = new LinkedHashMap<>();

    static {
        // 运动项目表（eventsimple）：补充业务工作簿常见的另一套列名。
        // 项目代码 / 项目名称 / 性别 主别名表已认，这里只补主表没有的列名。
        Map<String, String> eventSimple = new LinkedHashMap<>();
        // 项目地点（代码/名称）≡ 场地号/场地编码、场地/场地名称
        eventSimple.put("项目地点代码", "defaultVenueCode");
        eventSimple.put("项目地点编码", "defaultVenueCode");
        eventSimple.put("项目地点", "defaultVenue");
        // 组人数 / 批次组数 / 批时间 ≡ 每组人数 / 每批组数 / 每批所需时间(分)
        eventSimple.put("组人数", "maxPerHeat");
        eventSimple.put("批次组数", "concurrency");
        eventSimple.put("批时间", "perBatchMinutes");
        // 场地容量：径赛=跑道数（laneCount），与编排口径 HeatPlanMath「每组几道=min(每组人数,场地容量)」一致
        eventSimple.put("场地容量", "laneCount");
        // 项目最大人数 / 项目实际人数 ≡ 最大报名人数 / 上报人数
        eventSimple.put("项目最大人数", "maxParticipants");
        eventSimple.put("项目实际人数", "reportedHeadcount");
        EXTRA_ALIASES.put("eventsimple", eventSimple);
    }

    private ExcelAliasLibrary() {
    }

    /** 该类型的额外别名表（无则返回空表，不返回 null）。 */
    public static Map<String, String> aliasesOf(String type) {
        Map<String, String> m = type == null ? null : EXTRA_ALIASES.get(type);
        return m == null ? Map.of() : m;
    }

    /** 全部额外别名库（只读视图，供单测/文档核对）。 */
    public static Map<String, Map<String, String>> all() {
        return EXTRA_ALIASES;
    }
}

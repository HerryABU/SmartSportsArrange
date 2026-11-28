package com.sports.schedule.core.math;

/**
 * 标准编排口径下的「几组几道」纯函数。
 *
 * <p>业务语义（逻辑反转后）：项目先定义「每组需要多少人」({@code neededPerHeat})，
 * 再由下到上累计实际报名人数 ({@code entrants})，与场地容量 ({@code capacity}) 一起计算：
 * <ol>
 *   <li>每组几道 = min(每组需要人数, 场地容量)，不超过场地能力；</li>
 *   <li>组数 = ceil(实际报名人数 / 每组几道)，由累计人数决定；</li>
 *   <li>不满员组的道次从中间向两翼展开，空出两边道 —— 标准比赛编排的「两边不选」。</li>
 * </ol>
 *
 * <p>所有调用方（时长估算、道次分配、人数统计接口）必须共用这里，避免公式漂移。</p>
 */
public final class HeatPlanMath {

    private HeatPlanMath() {
    }

    /** 项目未显式定义「每组需要人数」时，按 8 道标准场次处理。 */
    public static final int DEFAULT_NEEDED_PER_HEAT = 8;

    /**
     * @param entrants      实际报名人数（由班主任上报逐条累计得出，或统一人数统计插更值）
     * @param neededPerHeat 每组需要人数（Event.maxPerHeat）
     * @param capacity      场地容量（跑道数 / 田赛工位数）
     */
    public record Plan(int entrants, int neededPerHeat, int capacity,
                       int lanesPerHeat, int heats, int[] lanes) {
        /** 不满员组空出的两边道数量。 */
        public int emptyEdgeLanes() {
            return Math.max(0, capacity - lanes.length);
        }
    }

    /** 每组几道：需要人数与场地容量取小，至少 1 道。 */
    public static int lanesPerHeat(Integer neededPerHeat, int capacity) {
        int cap = Math.max(1, capacity);
        int need = (neededPerHeat == null || neededPerHeat <= 0)
                ? DEFAULT_NEEDED_PER_HEAT : neededPerHeat;
        return Math.max(1, Math.min(need, cap));
    }

    /**
     * 不满员组的道次：从中间向两翼连续排，优先空出两边道。
     * 例：8 道 6 人 → 2/3/4/5/6/7 道（1、8 道不选）。
     */
    public static int[] centeredLanes(int count, int capacity) {
        int cap = Math.max(1, capacity);
        int n = Math.max(0, Math.min(count, cap));
        if (n == 0) return new int[0];
        int start = (cap - n) / 2 + 1;
        int[] lanes = new int[n];
        for (int i = 0; i < n; i++) lanes[i] = start + i;
        return lanes;
    }

    /** 按累计人数生成完整分组方案；lanes 为最后一组（可能不满员）实际占用道次。 */
    public static Plan plan(int entrants, Integer neededPerHeat, int capacity) {
        int cap = Math.max(1, capacity);
        int lanesPer = lanesPerHeat(neededPerHeat, cap);
        int total = Math.max(0, entrants);
        if (total == 0) return new Plan(0, lanesPer, cap, lanesPer, 1, new int[0]);
        int heats = Math.max(1, (int) Math.ceil((double) total / lanesPer));
        int last = total - (heats - 1) * lanesPer;
        if (last <= 0) last = lanesPer;
        return new Plan(total, lanesPer, cap, lanesPer, heats, centeredLanes(last, cap));
    }
}

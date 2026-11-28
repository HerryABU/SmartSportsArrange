package com.sports.schedule.rule;

import com.sports.schedule.opt.solver.Placement;
import com.sports.schedule.rule.RuleBasedScheduler.Assignment;
import com.sports.schedule.rule.RuleBasedScheduler.RulePlan;
import com.sports.schedule.rule.grouping.FixedLaneAssignment.Policy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 兼项规避偏好回归：多天错开 / 径赛优先田赛后放 / 100/200 米赶场缓冲。
 *
 * <p>这些偏好只影响候选排序，不改变冲突分级：径田同段仍是「可顺延」而非严重冲突。</p>
 */
@DisplayName("规则编排兼项规避偏好")
class RuleBasedSchedulerPreferenceTest {

    private final RuleBasedScheduler scheduler = new RuleBasedScheduler();

    private Placement p(String pool, int slot, int day, int start) {
        // 绝对分钟 = (day-1)*1440 + start；每天一个 08:00-18:00 窗口
        return new Placement(pool, slot, day - 1, day, "2026-09-2" + day, "上午", "田径场",
                start, 480, 600);
    }

    private List<Placement> twoDays(String pool) {
        List<Placement> out = new ArrayList<>();
        for (int day = 1; day <= 2; day++) {
            for (int off = 0; off <= 240; off += 5) {
                out.add(p(pool, 0, day, 480 + off));
            }
        }
        return out;
    }

    private List<Placement> oneDay(String pool) {
        List<Placement> out = new ArrayList<>();
        for (int off = 0; off <= 240; off += 5) {
            out.add(p(pool, 0, 1, 480 + off));
        }
        return out;
    }

    private RuleScheduleConfig cfg(boolean spread) {
        return new RuleScheduleConfig("rule", true, false, Policy.REGISTRATION, 15, 8, true,
                RuleScheduleConfig.DEFAULT_AI_ROUNDS, RuleScheduleConfig.DEFAULT_AI_LANE_STYLE,
                spread, spread ? "unlimited" : "fixed");
    }

    @Test
    @DisplayName("多天：共享运动员的项目错开到不同天，即使同一天可零冲突排下")
    void sharedAthletesSpreadAcrossDays() {
        List<Placement> cands = twoDays("径赛");
        RuleUnit a = new RuleUnit("A", 1L, "100米", "高一", true, false, "径赛", null,
                5, 10, 10, new long[]{1, 2}, cands);
        RuleUnit b = new RuleUnit("B", 2L, "200米", "高一", true, false, "径赛", null,
                5, 10, 10, new long[]{2, 3}, cands);
        RulePlan plan = scheduler.plan(List.of(a, b), cfg(true));
        assertEquals(2, plan.placedCount());
        Assignment aa = plan.assignments().get("A");
        Assignment bb = plan.assignments().get("B");
        assertEquals(1, aa.placement().getDay());
        assertEquals(2, bb.placement().getDay(),
                "共享运动员的 100/200 米必须错开到不同天，而不是挤在 day1 不同时刻");
        assertEquals(0, plan.residualConflicts());
    }

    @Test
    @DisplayName("单天：不开多天错开时，共享运动员的项目仍按时间错开")
    void noSpreadWhenSingleDay() {
        List<Placement> cands = oneDay("径赛");
        RuleUnit a = new RuleUnit("A", 1L, "100米", "高一", true, false, "径赛", null,
                5, 10, 10, new long[]{1, 2}, cands);
        RuleUnit b = new RuleUnit("B", 2L, "200米", "高一", true, false, "径赛", null,
                5, 10, 10, new long[]{2, 3}, cands);
        RulePlan plan = scheduler.plan(List.of(a, b), cfg(false));
        assertEquals(2, plan.placedCount());
        assertEquals(1, plan.assignments().get("B").placement().getDay());
        assertTrue(plan.assignments().get("B").placement().getStartMinute()
                >= plan.assignments().get("A").placement().getStartMinute() + 10);
    }

    @Test
    @DisplayName("径赛优先、田赛后放：100 米 + 田赛共享运动员，田赛须落后径赛缓冲之后")
    void fieldAfterSprint() {
        RuleUnit sprint = new RuleUnit("S", 1L, "100米", "高一", true, true, "径赛", null,
                5, 10, 10, new long[]{7}, oneDay("径赛"));
        RuleUnit field = new RuleUnit("F", 2L, "跳远", "高一", false, false, "田赛", null,
                5, 10, 10, new long[]{7}, oneDay("田赛"));
        RulePlan plan = scheduler.plan(List.of(sprint, field), cfg(false));
        assertEquals(2, plan.placedCount());
        int sprintStart = plan.assignments().get("S").placement().getStartMinute();
        int fieldStart = plan.assignments().get("F").placement().getStartMinute();
        assertTrue(fieldStart >= sprintStart + 10 + 15,
                "短跑结束后须留 15 分钟赶场缓冲，田赛才开赛；实际 sprint=" + sprintStart + " field=" + fieldStart);
    }
}

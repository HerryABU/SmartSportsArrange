package com.sports.schedule.core.math;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** 「每组需要人数 → 几组几道 → 两边道不选」标准口径单测 */
class HeatPlanMathTest {

    @Test
    void lanesPerHeatIsMinOfNeedAndCapacity() {
        assertEquals(8, HeatPlanMath.lanesPerHeat(8, 8));
        assertEquals(6, HeatPlanMath.lanesPerHeat(6, 8));
        assertEquals(8, HeatPlanMath.lanesPerHeat(10, 8), "需要人数不得超过场地容量");
        assertEquals(3, HeatPlanMath.lanesPerHeat(3, 3));
    }

    @Test
    void sixOfEightLanesLeavesBothEdgeLanesEmpty() {
        assertArrayEquals(new int[]{2, 3, 4, 5, 6, 7}, HeatPlanMath.centeredLanes(6, 8));
        assertEquals(2, HeatPlanMath.plan(6, 8, 8).emptyEdgeLanes());
    }

    @Test
    void heatsFollowAccumulatedEntrantsNotConfiguredMaximum() {
        HeatPlanMath.Plan p = HeatPlanMath.plan(18, 8, 8);
        assertEquals(8, p.lanesPerHeat());
        assertEquals(3, p.heats(), "18 人 / 每组 8 人 = 3 组（由实际上报人数决定）");
        assertArrayEquals(new int[]{4, 5}, p.lanes(), "末组 2 人仍从中间向两翼排（占 4/5 道）");

        HeatPlanMath.Plan small = HeatPlanMath.plan(6, 4, 8);
        assertEquals(4, small.lanesPerHeat(), "每组需要 4 人时不占满 8 道");
        assertEquals(2, small.heats());
    }

    @Test
    void zeroEntrantsStillKeepsOneHeatWithoutLanes() {
        HeatPlanMath.Plan p = HeatPlanMath.plan(0, 8, 8);
        assertEquals(1, p.heats());
        assertArrayEquals(new int[0], p.lanes());
    }
}

package com.sports.schedule.opt.solver;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 钉住「同日兼项间隔」分档罚分口径：交叉 200 / 缓冲内 150 / 30 分钟内 80 / 60 分钟内 30 / 其余 0。
 * 口径改动必须同步 {@code ScheduleConstraintProvider#sharedAthleteGap} 的注释与本测试。
 */
class SharedAthleteGapPenaltyTest {

    private static ScheduleUnit unit(int day, int startMinute, int duration) {
        ScheduleUnit u = new ScheduleUnit();
        u.setDuration(duration);
        u.setPlacement(new Placement("径赛", 0, 0, day, "2027-01-01", "上午", "主跑道",
                startMinute, startMinute, duration));
        return u;
    }

    @Test
    void gapBucketsArePinned() {
        // 同一天：A 09:00-09:40（start=540），B 四种间隔
        int day = 2, base = 540, durA = 40;
        // 区间交叉：B 08:50-09:10，落在 A 中段
        assertEquals(200, ScheduleConstraintProvider.sharedAthleteGapPenalty(
                unit(day, base, durA), unit(day, base - 10, 20)));
        // 缓冲内（间隔 10 分钟 < 15）
        assertEquals(150, ScheduleConstraintProvider.sharedAthleteGapPenalty(
                unit(day, base, durA), unit(day, base + durA + 10, 30)));
        // 30 分钟内（间隔 25 分钟）
        assertEquals(80, ScheduleConstraintProvider.sharedAthleteGapPenalty(
                unit(day, base, durA), unit(day, base + durA + 25, 30)));
        // 60 分钟内（间隔 45 分钟）
        assertEquals(30, ScheduleConstraintProvider.sharedAthleteGapPenalty(
                unit(day, base, durA), unit(day, base + durA + 45, 30)));
        // 60 分钟以上（间隔 90 分钟）
        assertEquals(0, ScheduleConstraintProvider.sharedAthleteGapPenalty(
                unit(day, base, durA), unit(day, base + durA + 90, 30)));
    }

    @Test
    void orderIndependent() {
        // 交换 a/b 顺序罚分不变（间隔语义对称）
        ScheduleUnit a = unit(1, 540, 40);
        ScheduleUnit b = unit(1, 540 + 40 + 10, 30);
        assertEquals(
                ScheduleConstraintProvider.sharedAthleteGapPenalty(a, b),
                ScheduleConstraintProvider.sharedAthleteGapPenalty(b, a));
    }
}

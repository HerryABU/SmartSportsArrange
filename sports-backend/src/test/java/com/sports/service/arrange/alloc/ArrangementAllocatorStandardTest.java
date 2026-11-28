package com.sports.service.arrange.alloc;

import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.schedule.core.math.ScheduleAnalysisMath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 标准组数/道数口径回归：
 * 定义每组需要人数 → 与场地容量取小 → 报名人数除以此值得组数；
 * 不满员组从中间道向两翼排，最外侧两边道不选。
 */
@DisplayName("标准几组几道与两边不选")
class ArrangementAllocatorStandardTest {

    private Event event(int maxPerHeat, int laneCount) {
        return Event.builder().track(true).laneCount(laneCount).defaultLanes(laneCount)
                .maxPerHeat(maxPerHeat).build();
    }

    @Test
    @DisplayName("每组需要人数优先，且不得超过场地容量")
    void requiredPerHeatCappedByVenue() {
        Event need6 = event(6, 8);
        assertEquals(6, ScheduleAnalysisMath.concurrencyOf(need6));
        assertEquals(6, ArrangementAllocator.resolveLanes(need6));

        Event need10 = event(10, 8);
        assertEquals(8, ScheduleAnalysisMath.concurrencyOf(need10));
        assertEquals(8, ArrangementAllocator.resolveLanes(need10));
    }

    @Test
    @DisplayName("8 道 6 人不满员：占 2/3/4/5/6/7 道，空出两边 1/8 道")
    void partialHeatAvoidsEdgeLanes() {
        Event e = event(8, 8);
        List<Athlete> athletes = IntStream.rangeClosed(1, 6)
                .mapToObj(i -> Athlete.builder().id((long) i)
                        .classInfo(ClassInfo.builder().id((long) i).name("Class-" + i).build())
                        .name("SMK-" + i).number("SMK-" + i).build())
                .toList();
        // 款型 = 班级均衡（默认款型），验证公共下游 assignLanes 同样执行两边不选
        AllocationResult r = new ArrangementAllocator(new RuleInjectionScorer(null))
                .allocate(e, athletes, 8, List.of(), null, false, "class", Map.of());
        assertEquals(1, r.heats(), "6 人 / 8 道应为 1 组不满员");
        List<Integer> lanes = r.heatsMatrix().get(0).stream()
                .map(Arrangement::getLane).sorted().toList();
        assertEquals(List.of(2, 3, 4, 5, 6, 7), lanes,
                "标准方法：两边道不选，中间向两翼填充");
    }
}

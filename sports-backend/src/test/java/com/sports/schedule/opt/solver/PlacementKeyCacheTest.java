package com.sports.schedule.opt.solver;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 求解热路径 key 缓存回归： Placement 的 binKey/dayStartKey/id 必须构造期缓存、语义不变。 */
@DisplayName("Placement key 缓存")
class PlacementKeyCacheTest {

    private Placement p() {
        return new Placement("TRACK", 1, 2, 3, "2026-09-20", "上午", "田径场", 540, 480, 300);
    }

    @Test
    @DisplayName("getBinKey/getDayStartKey 每次返回同一实例（热路径零字符串分配）")
    void keysAreCachedInstances() {
        Placement p = p();
        assertSame(p.getBinKey(), p.getBinKey(), "并发位 key 必须复用同一实例");
        assertSame(p.getDayStartKey(), p.getDayStartKey(), "同日同起点 key 必须复用同一实例");
    }

    @Test
    @DisplayName("缓存后的 key 字面值不变（与旧的即时拼接完全一致）")
    void cachedKeysKeepExactFormat() {
        Placement p = p();
        assertEquals("TRACK#1#2", p.getBinKey());
        assertEquals("3@540", p.getDayStartKey());
        assertEquals("TRACK#1#2@540", p.getId());
    }

    @Test
    @DisplayName("equals/hashCode 仍按 id 判定，不同落位不相等、集合去重正确")
    void equalityStillById() {
        Placement a = p();
        Placement b = p();
        Placement other = new Placement("TRACK", 1, 2, 3, "2026-09-20", "上午", "田径场", 600, 480, 300);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, other);
        Set<Placement> set = new HashSet<>();
        set.add(a);
        set.add(b);
        set.add(other);
        assertEquals(2, set.size());
    }
}

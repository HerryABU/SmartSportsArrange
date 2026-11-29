package com.sports.schedule.opt.solver;

import lombok.Getter;

/**
 * 一个可放置位置（约束求解的「问题事实」，不是计划变量）。
 *
 * <p>语义 = <b>并发池 × 槽位 × 时段窗口 × 窗口内起点</b>。即：把某个项目整块放进
 * 「径赛/田赛」的某个并发槽位、某个时段窗口内的某个起始分钟。</p>
 *
 * <p>把位置预先枚举成有限集合，是为了让求解器只做「选择」而不做「连续量推算」：
 * 值域大小 = 池数 × 槽位数 × 窗口数 × 起点档位数，实测在百量级，局部搜索绰绰有余。</p>
 */
@Getter
public class Placement {

    /**
     * 全局唯一标识：仅用于去重与日志可读性（形如 {@code 田赛#1#2@675}）。
     *
     * <p><b>刻意不标注 {@code @PlanningId}</b>：该注解的值只允许字母数字/空格/下划线/连字符/撇号，
     * 而这里为了人眼可读用了中文与 {@code #}、{@code @}。{@code @PlanningId} 只在多线程求解、
     * 需要跨线程定位实体时才必需，本场景是单线程求解，用 equals/hashCode 即可满足求解器需要。</p>
     */
    private final String id;

    /** 所属并发池标签：径赛 / 田赛 / 项目专用场地池 */
    private final String poolLabel;
    private final int slotIdx;
    private final int windowIdx;

    /** 第几个比赛日（从 1 起） */
    private final int day;
    private final String date;
    /** 时段名，如「上午」「下午」 */
    private final String slotName;
    /** 场地名（落库用） */
    private final String venue;

    /** 窗口内绝对起点（分钟，自当日 00:00 起算） */
    private final int startMinute;
    /** 该时段窗口的起点与容量（用于判断项目整块能否放得下） */
    private final int windowStartMinute;
    private final int windowCapacity;

    /**
     * 构造期缓存的两个 key（由 Lombok {@code @Getter} 暴露 getBinKey/getDayStartKey）。
     *
     * <p>这两个 key 在约束 join、重叠判定、贪心修复内层循环里被反复调用——每次现拼字符串
     * 会在评分热路径上产生大量短命 String，白白喂 GC。字段不可变且 Placement 本身是
     * 问题事实（构造后不再修改），缓存后所有调用返回同一实例，语义完全不变。</p>
     */
    private final String binKey;
    private final String dayStartKey;

    public Placement(String poolLabel, int slotIdx, int windowIdx, int day, String date, String slotName,
                     String venue, int startMinute, int windowStartMinute, int windowCapacity) {
        this.poolLabel = poolLabel;
        this.slotIdx = slotIdx;
        this.windowIdx = windowIdx;
        this.day = day;
        this.date = date;
        this.slotName = slotName;
        this.venue = venue;
        this.startMinute = startMinute;
        this.windowStartMinute = windowStartMinute;
        this.windowCapacity = windowCapacity;
        this.binKey = poolLabel + '#' + slotIdx + '#' + windowIdx;
        this.dayStartKey = day + "@" + startMinute;
        this.id = binKey + '@' + startMinute;
    }

    /** 该窗口的结束分钟（绝对） */
    public int getWindowEndMinute() {
        return windowStartMinute + windowCapacity;
    }

    /** 放到此处后还能用多少分钟（项目整块时长不得超过它） */
    public int getMaxDuration() {
        return getWindowEndMinute() - startMinute;
    }

    /** 跨天可比较的绝对分钟（兼项冲突跨天判定用） */
    public int getAbsoluteStartMinute() {
        return (day - 1) * 1440 + startMinute;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Placement other)) return false;
        return id.equals(other.id);
    }

    @Override
    public int hashCode() {
        // Objects.hash(id) 每次会分配一个 varargs 数组；id 本身已是唯一键，直接取其哈希即可。
        return id.hashCode();
    }

    @Override
    public String toString() {
        return id;
    }
}

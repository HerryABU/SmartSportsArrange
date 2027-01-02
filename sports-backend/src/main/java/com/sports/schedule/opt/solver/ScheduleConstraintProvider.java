package com.sports.schedule.opt.solver;

import ai.timefold.solver.core.api.score.HardMediumSoftScore;
import ai.timefold.solver.core.api.score.stream.Constraint;
import ai.timefold.solver.core.api.score.stream.ConstraintFactory;
import ai.timefold.solver.core.api.score.stream.ConstraintProvider;
import ai.timefold.solver.core.api.score.stream.Joiners;
import com.sports.schedule.rule.inject.RuleContext;
import com.sports.schedule.rule.inject.RuleInjectionHolder;
import com.sports.schedule.rule.inject.RuleInjectionService;
import com.sports.schedule.rule.inject.RuleOutcome;

import java.util.LinkedHashMap;
import java.util.Map;
import com.sports.schedule.core.primitive.Cursor;
import com.sports.service.arrange.ArrangementService;
import com.sports.service.arrange.ConflictService;
import com.sports.service.schedule.orchestra.ScheduleService;

/**
 * 赛程编排的约束定义（约束流）。
 *
 * <p>三层评分与赛会决策优先级一一对应，且<b>同一条口径只写一次</b>：</p>
 * <table border="1">
 *   <tr><th>层级</th><th>约束</th><th>含义</th></tr>
 *   <tr><td>硬</td><td>必须排入 / 时长合法 / 整块落在窗口内 / 自己的池</td><td>方案合法性</td></tr>
 *   <tr><td>硬</td><td>同并发位不重叠 / 同组同时开赛</td><td>资源与赛会惯例</td></tr>
 *   <tr><td>中</td><td>运动员兼项不撞车</td><td>与冲突检测端同口径（15 分钟缓冲）</td></tr>
 *   <tr><td>软</td><td>保留真实用时</td><td>替代「池级一刀切压缩」</td></tr>
 *   <tr><td>软</td><td>优先前面的比赛日 / 较早时段</td><td>赛程紧凑、现场从容</td></tr>
 * </table>
 *
 * <p><b>注意「同并发位不重叠」已经蕴含容量约束</b>：同一 bin 内所有项目都在窗口内且互不重叠，
 * 其时长之和必然 ≤ 窗口容量，因此无需再写一条冗余的容量约束（写重复约束只会让评分失真、
 * 让「硬分到底差多少」无法解读）。</p>
 *
 * <p><b>约束名一律用 ASCII 标识符，不要改成中文</b>：求解器对 {@code asConstraint(...)} 的名字
 * 有字符集校验（只允许字母数字/空格/下划线/连字符/撇号/括号/句点，且必须以字母数字开头），
 * 中文名会让求解器在启动期直接抛 {@code IllegalArgumentException}，表现为「一求解就失败并
 * 静默降级回贪心」——症状很隐蔽。中文含义见各方法上的 Javadoc。</p>
 */
public class ScheduleConstraintProvider implements ConstraintProvider {

    /**
     * 兼项缓冲（分钟）：与 {@code ConflictService.CONFLICT_BUFFER_MIN} 严格同值。
     *
     * <p>编排端与检测端若不同口径，就会出现「排的时候说不冲突、检测时又说冲突」的怪象，
     * 因此这里刻意重复声明同一个字面量，并在回归测试里断言两者相等。</p>
     */
    public static final int CONFLICT_BUFFER_MIN = 15;

    /** 比赛日顺延的软惩罚（每往后一天）：需显著大于「压缩 1 分钟」的惩罚，保证「不轻易跨天」 */
    private static final int DAY_PENALTY = 200;
    /** 当天时段顺延的软惩罚粒度：每 N 分钟记 1 分 */
    private static final int START_MINUTE_PENALTY_STEP = 5;
    /**
     * 项目块被打散的软惩罚：同一项目的组次被拆到不同比赛日。
     *
     * <p>这是「防止见缝插针」在求解期的抓手：项目本该成块排布，一旦跨天，
     * 说明中间被别的项目插了进去。取值需显著大于「压缩 1 分钟」（1 分），
     * 又小于跨一天（{@link #DAY_PENALTY}）——「项目被拆散」比「多占一天」更该避免。</p>
     */
    private static final int BLOCK_BREAK_PENALTY = 120;

    /**
     * 「尽可能减少工期」开关（时间三态里的 {@code days == -1}）。
     *
     * <p>求解器由 Timefold 反射实例化、不在 Spring 容器里，拿不到请求级配置，
     * 因此沿用本项目已有的静态桥模式（同 {@code RuleInjectionHolder}）：
     * 由 {@code ScheduleService} 在求解前设置、求解后复位。</p>
     *
     * <p><b>必须用 ThreadLocal 而非普通 static</b>：{@code autoSchedule} 可由多个请求并发进入，
     * 静态布尔会让 A 请求的「尽可能减少」在 A 求解未结束时被 B 的 {@code finally} 复位，
     * 或被 B 的配置覆盖——结果不可复现、用户拿到别人的配置。ThreadLocal 把开关隔离到
     * 求解线程；本项目求解是同步单线程（{@code Solver.solve()} 在调用线程执行，
     * SolverConfigFactory 未配置 move thread），设置与评分必然同一线程，故可安全读取。</p>
     *
     * <p>开启后跨天惩罚放大 {@link #MINIMIZE_DAY_FACTOR} 倍 —— 让求解器宁可把项目挤进
     * 同一时段，也不轻易多占一天。这才是「尽可能减少」与「不限（0）」的实质差别。</p>
     */
    private static final ThreadLocal<Boolean> MINIMIZE_DAYS_MODE = ThreadLocal.withInitial(() -> false);
    private static final int MINIMIZE_DAY_FACTOR = 5;

    /**
     * 多天错开：可用比赛日 > 1 时，有共同运动员的项目应尽量分散到不同天。
     * 与 {@link #MINIMIZE_DAYS_MODE} 一样由 ScheduleService 通过 ThreadLocal 桥设置并清理。
     */
    private static final ThreadLocal<Boolean> SPREAD_SHARED_DAYS_MODE = ThreadLocal.withInitial(() -> false);

    /** 由 ScheduleService 在求解前调用；求解结束必须 {@link #clearSolveModes()}。 */
    public static void setMinimizeDaysMode(boolean v) {
        MINIMIZE_DAYS_MODE.set(v);
    }

    /** 多天错开开关（Timefold 由反射实例化，拿不到请求级配置，只能走静态桥）。 */
    public static void setSpreadSharedDaysMode(boolean v) {
        SPREAD_SHARED_DAYS_MODE.set(v);
    }

    /**
     * 求解结束后成对清理两个开关。用 {@code remove()} 而非 {@code set(false)}：
     * 线程会被容器复用，残留的 ThreadLocalMap 条目既是内存泄漏也是下个请求的脏状态。
     */
    public static void clearSolveModes() {
        MINIMIZE_DAYS_MODE.remove();
        SPREAD_SHARED_DAYS_MODE.remove();
    }

    /** 当前跨天惩罚：`尽可能减少` 时放大，其余情况用基准值。 */
    private static int dayPenalty() {
        return Boolean.TRUE.equals(MINIMIZE_DAYS_MODE.get())
                ? DAY_PENALTY * MINIMIZE_DAY_FACTOR : DAY_PENALTY;
    }

    /**
     * 判定「项目块是否被打散」：同一项目的两个已排组次落在不同比赛日。
     *
     * <p>抽成静态纯函数是为了**可测**：Timefold 的约束方法必须拿到 {@code ConstraintFactory}
     * 才能触发，单测里造不出来；把判定逻辑独立出来后，约束与测试共用同一份实现，
     * 测的就是真实语义而不是「方法存在」这种空话。</p>
     */
    static boolean breaksBlock(ScheduleUnit a, ScheduleUnit b) {
        return a != null && b != null
                && a.isPlaced() && b.isPlaced()
                && a.getEventId() != null && a.getEventId().equals(b.getEventId())
                && a.getPlacement().getDay() != b.getPlacement().getDay();
    }

    /** 测试探针：块状惩罚值（供断言用，不参与业务逻辑）。 */
    static int blockBreakPenaltyForTest() {
        return BLOCK_BREAK_PENALTY;
    }

    /** 测试探针：当前跨天惩罚（供断言 `尽可能减少` 开关是否生效）。 */
    static int dayPenaltyForTest() {
        return dayPenalty();
    }

    /** 测试探针：多天错开开关（供断言两个开关在并发请求间互不污染）。 */
    static boolean spreadSharedForTest() {
        return Boolean.TRUE.equals(SPREAD_SHARED_DAYS_MODE.get());
    }

    @Override
    public Constraint[] defineConstraints(ConstraintFactory cf) {
        return new Constraint[] {
                mustBePlaced(cf),
                durationMustRespectFloor(cf),
                mustFitIntoWindow(cf),
                mustUseOwnPool(cf),
                mustNotOverlapInBin(cf),
                groupMustStartTogether(cf),
                athleteMustNotClash(cf),
                spreadSharedAcrossDays(cf),
                fieldAfterTrack(cf),
                projectBlockContiguity(cf),
                keepRealDuration(cf),
                preferEarlierDay(cf),
                preferEarlierStart(cf),
                // 规则注入（形态一）：用户规则片段 → 动态约束。未配置脚本时零成本短路。
                ruleInjectionHard(cf),
                ruleInjectionMedium(cf),
                ruleInjectionSoft(cf),
        };
    }

    // ==================== 规则注入（形态一 → 动态约束） ====================

    /**
     * 硬：用户规则片段判定的「否决 / 硬违规」。权重取规则累计 hard（veto 记 1）。
     *
     * <p>约束名必须 ASCII（见类注释）；规则来自 {@link RuleInjectionHolder}（Spring 绑定），
     * 无启用脚本时 {@code active()} 为 false，本约束不产生任何评分与开销。</p>
     */
    private Constraint ruleInjectionHard(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && RuleInjectionHolder.active())
                .filter(u -> ruleHard(u) > 0)
                .penalize(HardMediumSoftScore.ONE_HARD, u -> clamp(ruleHard(u)))
                .asConstraint("ruleInjectionHard");
    }

    /** 中：用户规则片段累计的 medium 惩罚。 */
    private Constraint ruleInjectionMedium(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && RuleInjectionHolder.active())
                .filter(u -> ruleMedium(u) > 0)
                .penalize(HardMediumSoftScore.ONE_MEDIUM, u -> clamp(ruleMedium(u)))
                .asConstraint("ruleInjectionMedium");
    }

    /** 软：用户规则片段累计的 soft 惩罚。 */
    private Constraint ruleInjectionSoft(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && RuleInjectionHolder.active())
                .filter(u -> ruleSoft(u) > 0)
                .penalize(HardMediumSoftScore.ONE_SOFT, u -> clamp(ruleSoft(u)))
                .asConstraint("ruleInjectionSoft");
    }

    private static int clamp(long v) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, v));
    }

    static long ruleHard(ScheduleUnit u) {
        RuleOutcome o = ruleOutcomeOf(u);
        return o.veto() ? Math.max(1, o.hard()) : o.hard();
    }

    static long ruleMedium(ScheduleUnit u) {
        return ruleOutcomeOf(u).medium();
    }

    static long ruleSoft(ScheduleUnit u) {
        return ruleOutcomeOf(u).soft();
    }

    /** 评估单元当前落位下的规则注入结果（按「单元|落位」记忆，避免热路径重复求值）。 */
    static RuleOutcome ruleOutcomeOf(ScheduleUnit u) {
        RuleInjectionService svc = RuleInjectionHolder.get();
        if (svc == null || u == null || !u.isPlaced() || u.getPlacement() == null) {
            return RuleOutcome.empty();
        }
        Placement p = u.getPlacement();
        String key = u.getKey() + "|" + p.getDay() + "|" + p.getStartMinute() + "|"
                + p.getPoolLabel() + "|" + u.getDuration();
        // 惰性构造：同一单元一次评分被 3 条约束各求值 2 次（filter + penalize），
        // 命中 memo 的 5 次不再构造 LinkedHashMap/RuleContext，省掉热路径上的 GC 压力。
        return svc.assessCached(key, () -> ruleContextOf(u));
    }

    /**
     * 组装规则上下文：约束流可见的字段（事件/年级/场池/落位）——用户规则片段据此判定。
     *
     * <p>⚠️ {@code event.*} 取自 {@link ScheduleUnit#getEventAttrs()}，其键与
     * {@code ArrangementService#ruleContextOf} 对齐（category/track/team/teamMembers/venueCode/gradeGroup…）。
     * 若此处另起一套字段名，同一份脚本在「编排注入」与「求解约束」两条路径上语义就会不一致——
     * 典型症状是规则在编排时生效、求解时静默失效。</p>
     *
     * <p>求解侧按「单元」粒度评估，因此不提供编排侧的 {@code heat}/{@code lane}/{@code athlete.*}
     * （单元不含单个运动员），需要按运动员/道次判定的规则请用编排侧或改用 {@code placement.*}。</p>
     */
    static RuleContext ruleContextOf(ScheduleUnit u) {
        Map<String, Object> ev = new LinkedHashMap<>();
        if (u.getEventAttrs() != null) {
            ev.putAll(u.getEventAttrs());
        }
        // 兜底：即便未携带附加属性，也保证 id/name/track 可按同一组键取到
        ev.putIfAbsent("id", u.getEventId());
        ev.putIfAbsent("name", u.getEventName());
        ev.putIfAbsent("track", u.isTrack());
        Map<String, Object> pl = new LinkedHashMap<>();
        Placement p = u.getPlacement();
        if (p != null) {
            pl.put("day", p.getDay());
            pl.put("startMinute", p.getStartMinute());
            pl.put("poolLabel", p.getPoolLabel());
        }
        return RuleContext.builder()
                .put("event", ev)
                .put("grade", u.getGrade())
                .put("track", u.isTrack())
                .put("poolLabel", u.getPoolLabel())
                .put("groupKey", u.getGroupKey())
                .put("duration", u.getDuration())
                .put("placement", pl)
                .build();
    }

    /** 硬：每个单元都必须落到某个位置上（排不下就得如实报，而不是悄悄丢失） */
    private Constraint mustBePlaced(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> !u.isPlaced())
                .penalize(HardMediumSoftScore.ONE_HARD)
                .asConstraint("mustBeAssigned");
    }

    /** 硬：时长不得低于可执行下限（求解器若把项目压到无法执行，方案就无意义） */
    private Constraint durationMustRespectFloor(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.getDuration() != null && u.getDuration() < u.getMinDuration())
                .penalize(HardMediumSoftScore.ONE_HARD)
                .asConstraint("durationRespectsFloor");
    }

    /** 硬：项目时间是编排的原子单位——整块必须落在时段窗口内，不得跨窗口溢出 */
    private Constraint mustFitIntoWindow(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced()
                        && u.getPlacement().getStartMinute() + u.getDuration() > u.getPlacement().getWindowEndMinute())
                .penalize(HardMediumSoftScore.ONE_HARD)
                .asConstraint("mustFitIntoWindow");
    }

    /** 硬：项目只能落在自己的并发池（径赛项目不能占用田赛位，反之亦然） */
    private Constraint mustUseOwnPool(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.getPlacement() != null && !u.getPoolLabel().equals(u.getPlacement().getPoolLabel()))
                .penalize(HardMediumSoftScore.ONE_HARD)
                .asConstraint("mustUseOwnPool");
    }

    /**
     * 硬：同一并发位（池 × 槽位 × 窗口）内两个项目不得时间重叠，且需保留段前间隔。
     *
     * <p>间隔取两者较小值：不同项目的轮次间隔可能不同，取小值可以保证「谁都不会被压到别人的
     * 尾巴上」，同时不至于因为某个项目间隔大就把整块时间浪费掉。</p>
     */
    private Constraint mustNotOverlapInBin(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced())
                .join(ScheduleUnit.class,
                        Joiners.equal(u -> u.getPlacement() == null ? "" : u.getPlacement().getBinKey()),
                        Joiners.lessThan(ScheduleUnit::getKey))
                .filter((a, b) -> b.isPlaced() && overlaps(a, b))
                .penalize(HardMediumSoftScore.ONE_HARD)
                .asConstraint("mustNotOverlapInBin");
    }

    /** 硬：同组同年级的田赛项目必须同时开赛（同一天、同一分钟，各占自己的并发位） */
    private Constraint groupMustStartTogether(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && u.getGroupKey() != null)
                .join(ScheduleUnit.class,
                        Joiners.equal(ScheduleUnit::getGroupKey),
                        Joiners.lessThan(ScheduleUnit::getKey))
                .filter((a, b) -> b.isPlaced() && b.getGroupKey() != null
                        && !a.getPlacement().getDayStartKey().equals(b.getPlacement().getDayStartKey()))
                .penalize(HardMediumSoftScore.ONE_HARD)
                .asConstraint("groupMustStartTogether");
    }

    /**
     * 中：兼报多项的运动员不得在同一时刻被叫到两处（含 15 分钟赶场缓冲）。
     *
     * <p>放「中」而不放「硬」是刻意设计：容量客观不足时，硬约束会让求解器直接无解，
     * 而现场要的是「给出一个冲突最少的可行方案，再告诉我还差多少」。三层评分正好表达这点。</p>
     */
    private Constraint athleteMustNotClash(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && u.hasAthletes())
                .join(ScheduleUnit.class, Joiners.lessThan(ScheduleUnit::getKey))
                .filter((a, b) -> b.isPlaced() && b.hasAthletes()
                        && a.sharesAthlete(b) && athleteClash(a, b))
                .penalize(HardMediumSoftScore.ONE_MEDIUM)
                .asConstraint("athleteMustNotClash");
    }

    /**
     * 软：多天时把有共同运动员的项目错开到不同天——即使径田可并行也不挤在同一天。
     * 与 preferEarlierDay（压缩工期）形成对冲：错开是「兼项规避」的主动手段。
     */
    private Constraint spreadSharedAcrossDays(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> Boolean.TRUE.equals(SPREAD_SHARED_DAYS_MODE.get())
                        && u.isPlaced() && u.hasAthletes())
                .join(ScheduleUnit.class, Joiners.lessThan(ScheduleUnit::getKey))
                .filter((a, b) -> b.isPlaced() && b.hasAthletes()
                        && a.sharesAthlete(b)
                        && a.getPlacement().getDay() == b.getPlacement().getDay())
                .penalize(HardMediumSoftScore.ONE_SOFT, (a, b) -> 50)
                .asConstraint("spreadSharedAcrossDays");
    }

    /**
     * 软：无法消除的兼项按「同日间隔」分档计价（先保留、再拉开）。
     *
     * <p>语义：同一运动员的两个项目若被迫落在同一天，两个组批时间窗的间隔越小罚分越高，
     * 驱动求解器在同一天内把两个项目尽量拉远；跨天由 {@code spreadSharedAcrossDays} 处理，
     * 这里只管「同一天躲不掉」的部分。分档：</p>
     * <ul>
     *   <li>区间交叉（gap &lt; 0）→ 200：比块断裂 120 更重，含径田交叉（此前免费）；</li>
     *   <li>间隔 &lt; 缓冲 15 分钟 → 150：等于贴着跑；</li>
     *   <li>间隔 &lt; 30 分钟 → 80；间隔 &lt; 60 分钟 → 30；其余 → 0。</li>
     * </ul>
     *
     * <p>权重刻意压过「同批无同班人」的道次班级分散偏好（结构层小整数代价）：
     * 宁可班级分散差一点，也要给兼项运动员留出赶场时间。</p>
     */
    private Constraint sharedAthleteGap(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && u.hasAthletes())
                .join(ScheduleUnit.class, Joiners.lessThan(ScheduleUnit::getKey))
                .filter((a, b) -> b.isPlaced() && b.hasAthletes()
                        && a.sharesAthlete(b)
                        && a.getPlacement().getDay() == b.getPlacement().getDay())
                .penalize(HardMediumSoftScore.ONE_SOFT, ScheduleConstraintProvider::sharedAthleteGapPenalty)
                .asConstraint("sharedAthleteGap");
    }

    /** 同日兼项间隔罚分（供测试与解释性上报复用同一口径） */
    public static int sharedAthleteGapPenalty(ScheduleUnit a, ScheduleUnit b) {
        int startA = a.getPlacement().getAbsoluteStartMinute();
        int endA = startA + a.getDuration();
        int startB = b.getPlacement().getAbsoluteStartMinute();
        int endB = startB + b.getDuration();
        int gap = Math.max(startA, startB) - Math.min(endA, endB);   // <0 即区间交叉
        if (gap < 0) return 200;
        if (gap < CONFLICT_BUFFER_MIN) return 150;
        if (gap < 30) return 80;
        if (gap < 60) return 30;
        return 0;
    }

    /**
     * 软：径赛优先、田赛后放——同一运动员的田赛若早于/紧贴径赛结束，记软罚分。
     * 只影响排序偏好，不改变「径田可顺延」的非致命分级。
     */
    private Constraint fieldAfterTrack(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && u.hasAthletes())
                .join(ScheduleUnit.class, Joiners.lessThan(ScheduleUnit::getKey))
                .filter((a, b) -> b.isPlaced() && b.hasAthletes()
                        && a.isTrack() != b.isTrack()
                        && a.sharesAthlete(b)
                        && a.getPlacement().getDay() == b.getPlacement().getDay())
                .penalize(HardMediumSoftScore.ONE_SOFT, (a, b) -> {
                    ScheduleUnit field = a.isTrack() ? b : a;
                    ScheduleUnit track = a.isTrack() ? a : b;
                    int fieldStart = field.getPlacement().getAbsoluteStartMinute();
                    int trackEnd = track.getPlacement().getAbsoluteStartMinute() + track.getDuration();
                    return fieldStart < trackEnd + CONFLICT_BUFFER_MIN ? 10 : 0;
                })
                .asConstraint("fieldAfterTrack");
    }

    /**
     * 软：尽量保留项目真实用时（压缩 1 分钟记 1 分）。
     *
     * <p>这是替代「池级统一等比压缩」的关键：求解器可以在紧凑处多压、在宽松处不压，
     * 而统一比例做不到这件事。</p>
     */
    private Constraint keepRealDuration(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.getDuration() != null && u.getDuration() < u.getRawDuration())
                .penalize(HardMediumSoftScore.ONE_SOFT, u -> u.getRawDuration() - u.getDuration())
                .asConstraint("keepRealDuration");
    }

    /**
     * 软：<b>项目块完整性</b> —— 同一项目的组次必须聚拢，不许被别的项目「见缝插针」打散。
     *
     * <p>用户诉求里反复强调「项目必须是块状，不能见缝插针乱排」。原来的约束集里只有
     * {@link #groupMustStartTogether}（同组<b>同时刻开赛</b>），那是「同时开始」而不是
     * 「连续成块」—— 一个项目的 6 个组次可以分别排在第 1、3、5 天且完全不违规。
     * 本约束补上这一层：同项目跨天即罚，把「块状」变成求解器真的会去优化的目标。</p>
     *
     * <p>为何用软约束而不是硬约束：容量客观不足时硬约束会让求解器直接无解，
     * 而现场要的是「给一个最不碎片的可行方案，并告诉我差多少」。这也与
     * {@link #athleteMustNotClash} 的三层评分设计保持一致。</p>
     */
    private Constraint projectBlockContiguity(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(u -> u.isPlaced() && u.getEventId() != null)
                .join(ScheduleUnit.class,
                        Joiners.equal(ScheduleUnit::getEventId),
                        Joiners.lessThan(ScheduleUnit::getKey))
                .filter(ScheduleConstraintProvider::breaksBlock)
                .penalize(HardMediumSoftScore.ONE_SOFT, (a, b) -> BLOCK_BREAK_PENALTY)
                .asConstraint("projectBlockContiguity");
    }

    /** 软：优先排在前面的比赛日（跨天代价高，避免赛程无谓拉长） */
    private Constraint preferEarlierDay(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(ScheduleUnit::isPlaced)
                .penalize(HardMediumSoftScore.ONE_SOFT,
                        u -> Math.max(0, u.getPlacement().getDay() - 1) * dayPenalty())
                .asConstraint("preferEarlierDay");
    }

    /** 软：当天优先排在较早时段（同一天内更紧凑、更早收工） */
    private Constraint preferEarlierStart(ConstraintFactory cf) {
        return cf.forEachIncludingUnassigned(ScheduleUnit.class)
                .filter(ScheduleUnit::isPlaced)
                .penalize(HardMediumSoftScore.ONE_SOFT,
                        u -> Math.max(0, u.getPlacement().getStartMinute()) / START_MINUTE_PENALTY_STEP)
                .asConstraint("preferEarlierStart");
    }

    // ==================== 判定工具 ====================

    /** 同并发位内是否重叠（含段前间隔，口径与贪心放置的 Cursor 一致） */
    static boolean overlaps(ScheduleUnit a, ScheduleUnit b) {
        if (!a.getPlacement().getBinKey().equals(b.getPlacement().getBinKey())) return false;
        int gap = Math.min(a.getInterval(), b.getInterval());
        int aS = a.getPlacement().getStartMinute();
        int aE = aS + a.getDuration();
        int bS = b.getPlacement().getStartMinute();
        int bE = bS + b.getDuration();
        return aS < bE + gap && bS < aE + gap;
    }

    /**
     * 运动员是否有两个项目赶不上——口径同 ConflictMath / ConflictService：
     * ① 跨天隔离（隔夜不算赶不上）；② 径田同段属可顺延、非致命，求解器不应为此罚分。
     */
    public static boolean athleteClash(ScheduleUnit a, ScheduleUnit b) {
        if (a.getPlacement() == null || b.getPlacement() == null
                || a.getDuration() == null || b.getDuration() == null) {
            return false;   // 未排入的单元不参与冲突判定（约束流/修复算子在混合状态下也会调用）
        }
        if (a.getPlacement().getDay() != b.getPlacement().getDay()) return false;  // 跨天隔离
        if (a.isTrack() != b.isTrack()) return false;  // 径田可顺延：径赛后直接去田赛
        return athleteClash(a.getPlacement().getAbsoluteStartMinute(), a.getDuration(),
                b.getPlacement().getAbsoluteStartMinute(), b.getDuration());
    }

    /**
     * 运动员冲突判定的绝对分钟重载：供「候选落位评估」复用同一公式——
     * 被修复的单元还没有落位，只能用候选位置的绝对起点参与判定。
     */
    public static boolean athleteClash(int absStartA, int durationA, int absStartB, int durationB) {
        return absStartA < absStartB + durationB + CONFLICT_BUFFER_MIN
                && absStartB < absStartA + durationA + CONFLICT_BUFFER_MIN;
    }
}

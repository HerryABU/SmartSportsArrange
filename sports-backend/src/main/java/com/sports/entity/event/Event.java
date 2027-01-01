package com.sports.entity.event;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;
import com.sports.common.util.GenderUtil;
import com.sports.service.excel.importing.ExcelService;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "event", indexes = {
        @Index(name = "idx_event_category", columnList = "category"),
        @Index(name = "idx_event_gender_limit", columnList = "gender_limit"),
        @Index(name = "idx_event_code", columnList = "code")
})
@SQLRestriction("deleted_at IS NULL")
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 50)
    private String name;

    @Column(length = 20, unique = true)
    private String code;

    @Column(length = 20)
    @JsonProperty("eventType")
    private String category;

    @Column(length = 20)
    private String distanceType;

    // ==================== 表格2 字段（项目字典） ====================

    /**
     * 是否田径（径赛）。true=径赛（跑道竞速，占道次）；false=田赛（跳跃/投掷，不占道次）。
     * 对应表格2 的 C 列「是否田径」。
     */
    @Column
    @Builder.Default
    @JsonProperty("isTrack")
    private Boolean track = true;

    /**
     * 道次数。田赛固定为 0；径赛为实际跑道数（如 8）。
     * 对应表格2 的 D 列「道次（如果田赛，写0）」。
     */
    @Column
    @Builder.Default
    @JsonProperty("laneCount")
    private Integer laneCount = 8;

    /**
     * 是否团体赛（接力 / 集体项目）。对应表格1 的 G 列「是否团体赛，数量」。
     */
    @Column
    @Builder.Default
    @JsonProperty("isTeam")
    private Boolean team = false;

    /**
     * 团体赛每队人数；0 表示非团体赛。对应表格1 的 G 列数量部分。
     */
    @Column
    @Builder.Default
    @JsonProperty("teamSize")
    private Integer teamMembers = 0;

    // ==================== 赛程调度参数 ====================

    /** 单个项目最大用时（分钟）；为空时回退到全局配置 */
    @Column
    @JsonProperty("maxDurationMinutes")
    private Integer maxDurationMinutes;

    /** 该项目结束后与下一项目的间隔时间（分钟）；为空时回退到全局配置 */
    @Column
    @JsonProperty("intervalMinutes")
    private Integer intervalMinutes;

    /**
     * 项目内并发人数（1~n）：同一时刻该项目可同时进行的人数（田赛=工位数/试跳位，径赛=每组人数）。
     * <p>径赛留空时按道次数（{@link #laneCount}）计算；田赛留空按 1（逐个进行）。</p>
     * <p>时长估算公式：轮次 = ceil(参赛人数 / concurrency)，径赛每轮 heatMinutes、田赛每轮 fieldPerAthleteMinutes。</p>
     */
    @Column
    @JsonProperty("concurrency")
    private Integer concurrency;

    /** 每组次人数（每组/每批同时上场人数）：径赛=道次、田赛=1、游泳=泳道数；用于折算轮次 */
    @Column
    @JsonProperty("groupSize")
    private Integer groupSize;

    /**
     * 田赛并行捆绑组：填同一个字母（如 A、B、C…）的项目视为一组，编排时**安排在同一时段并行进行**；
     * 留空表示不受限制、由编排算法自动安排。对应表格2 的「并行捆绑组」列。
     */
    @Column(length = 10)
    @JsonProperty("bundleGroup")
    private String bundleGroup;

    /**
     * 组次裁判数量：每个组次（heat / 组 / 轮）需要安排的裁判人数。
     * <p>田赛如立定跳远：一组次 5 人需 x 名裁判 → 填 x；拔河：一组 3 人 → 填 3；
     * 若 N 组并行，仍按单组填写，系统按「组次裁判数量」为每组分别安排。
     * 留空 / 0 表示该项目不需要安排裁判。</p>
     */
    @Column
    @JsonProperty("refereesPerGroup")
    private Integer refereesPerGroup;

    /**
     * 抽签（随机道次）：true 时组内道次按随机抽签分配（xxx、yyy 同组随机占位，
     * 而非按班级顺序固定 x 在 1 道、y 在 2 道）。仅作用于非人工锁定占用的道次。
     */
    @Column
    @Builder.Default
    @JsonProperty("drawLots")
    private Boolean drawLots = false;

    /**
     * @deprecated 已由「并发位数」模型取代（见 {@link #concurrency} 与全局 trackSlots/fieldSlots）。
     *             该字段仅为兼容历史数据保留，不再参与任何编排计算。
     */
    @Deprecated
    @Column(length = 20)
    @JsonProperty("scheduleMode")
    private String scheduleMode;

    /** 默认比赛场地名称 */
    @Column(length = 50)
    @JsonProperty("defaultVenue")
    private String defaultVenue;

    /**
     * 默认比赛场地编码（与全局 venues 的 code 对应）。
     * 指定后，该项目编排时固定使用对应场地（建立独立并发池），可与其他场地并行；
     * 例如游泳（属特殊径赛）指定独立场馆编码后，即可在主径赛场地之外「同排」。
     * 留空则按类别（径赛/田赛）使用默认并发池。对应表格2 的「场地编码」列。
     */
    @Column(length = 20)
    @JsonProperty("defaultVenueCode")
    private String defaultVenueCode;

    /**
     * 性别限制：中文组别（男子组/女子组/混合组）或 M/F；null = 不限性别。
     *
     * <p>U22/B19：JSON 契约主键为 {@code gender}（与前端 Events.vue 一致），
     * 但该字段的 Java 名 / Excel 导入列键是 {@code genderLimit}（见 ExcelService 的
     * COLUMN_ALIASES）。历史上有客户按字段名发 {@code genderLimit}，因不在契约里被 Jackson
     * 静默丢弃 → 库中为空 → 「不限性别」 → 自动编排时男女两组都去排，空组抛
     * 「没有符合条件的已审核报名记录」并毒化外层事务导致整个接口 500。
     * 这里用 {@link JsonAlias} 同时接受两种键名，从入口消除这一类静默丢字段的坑。</p>
     *
     * <p>兼容写法归一化见 {@link com.sports.common.util.GenderUtil}（男子组/M、女子组/F 双轨）。</p>
     */
    @Column(length = 10)
    @JsonProperty("gender")
    @JsonAlias({"genderLimit"})
    private String genderLimit;

    /** 年级组（如"高一年级"、"初二年级"等） */
    @Column(length = 20)
    @JsonProperty("gradeGroup")
    private String gradeGroup;

    @Column
    @Builder.Default
    private Integer defaultLanes = 8;

    @Column
    @Builder.Default
    private Boolean needHeats = true;

    /**
     * 每组需要人数（标准口径）：先定义每组几人，再与场地容量取小得到每组几道，
     * 组数由实际报名人数决定。旧的「每组上限」语义已废弃。
     */
    @Column
    @Builder.Default
    private Integer maxPerHeat = 8;

    /**
     * 统一人数统计（Excel 插更）：&gt;0 时作为该项目实际上报人数的权威值；
     * 为空/0 时回落到报名表逐条累计的已审核人数。这样既支持班主任从下到上上报，
     * 也支持组委会一次性汇总统计覆盖，二者不会互相覆盖。
     */
    @Column
    @JsonProperty("reportedHeadcount")
    private Integer reportedHeadcount;

    /** 最大报名人数 */
    @Column
    @JsonProperty("maxParticipants")
    private Integer maxParticipants;

    /**
     * 每班人数限制：该项目每个班级最多可报名的人数（0/null 表示不限制）。
     * 班主任/教师报名时按班级维度校验：若项目设定了每班人数限制，超出则拒绝报名（未设定则不限制，
     * 回退体育老师可配置的全局每班每项上限 maxAthletesPerEvent）。
     */
    @Column
    @JsonProperty("maxPerClass")
    private Integer maxPerClass;

    /**
     * 项目每批所需时间（分钟）：覆盖全局 heatMinutes / fieldPerAthleteMinutes，
     * 用于「每批/每组同时上场一批人」的精确时长估算（如趣味项目一组 5 分钟）。
     * 为空时回退到全局配置。
     */
    @Column
    @JsonProperty("perBatchMinutes")
    private Integer perBatchMinutes;

    /**
     * 趣味运动会标记：true 时该项目作为「特殊的田赛」处理——占用田赛并行池、
     * 不占道次、使用与田赛相同的分组/并行逻辑（含球赛等集体趣味项目）。
     */
    @Column
    @Builder.Default
    @JsonProperty("funSports")
    private Boolean funSports = false;

    /**
     * 小组合作标记：true 时该项目视为「小组合作」项目，编排时与同年级同合作组的其他项目
     * 自动合并到同一时段并行进行（复用并行捆绑组机制）。
     */
    @Column
    @Builder.Default
    @JsonProperty("cooperative")
    private Boolean cooperative = false;

    /**
     * 占用跑道但使用田赛方法：true 时该项目（多为趣味项目）虽用田赛方法（不占道次、并行），
     * 但实体占用跑道场地，因此必须与真正的径赛项目在时间上「错开」（互不重叠），
     * 避免跑道被径赛与趣味项目同时占用。
     */
    @Column
    @Builder.Default
    @JsonProperty("occupiesTrack")
    private Boolean occupiesTrack = false;

    @Column
    @Builder.Default
    private Integer advanceCount = 8;

    /**
     * 排名顺序（1 = 从大到小，0 = 从小到大）。口径见 {@link com.sports.common.util.QualifyPolicy}。
     *
     * <p>径赛是时间（越小越好）→ 0；田赛是距离/高度（越大越好）→ 1。
     * 默认 0 是<b>为了与历史行为一致</b>：加字段不能悄悄改写已有项目的晋级名单。</p>
     *
     * <p>⚠️ <b>只进入筛选链</b>（预赛淘汰晋级、组内名次），<b>不进入编排</b>——
     * 编排不读本字段，改它不会影响赛程与道次。</p>
     */
    @Column
    @Builder.Default
    private Integer rankOrder = 0;

    /**
     * 筛选后剩下的百分比（如 30 = 前 30% 晋级），与 {@link #advanceCount} 二选一。
     *
     * <p>两者都配时<b>百分比优先</b>——因为 advanceCount 带默认值 8，若人数优先，
     * 新填的百分比会被默认值悄悄顶掉。优先级与折算法见
     * {@link com.sports.common.util.QualifyPolicy#resolveQuota}。</p>
     *
     * <p>⚠️ 同 {@link #rankOrder}：只进筛选链，不进编排。</p>
     */
    @Column
    private Double advancePercent;

    /**
     * 已审核报名人数（<b>派生值，不入库</b>）：供前端在「筛选后百分比 ↔ 筛选后人数」双向折算时
     * 选基数——实际报名人数 &lt; 最大报名人数时，两种基数算出的名额不同，必须让用户看得见并可选。
     *
     * <p>由 {@code EventService.list} 用一次分组查询回填；单条 getById 不回填（列表页才有必要）。</p>
     */
    @Transient
    private Long approvedCount;

    @Column(length = 20)
    @Builder.Default
    private String scoringType = "global";

    @Column(columnDefinition = "JSON")
    private String scoringRules;

    @Column
    @Builder.Default
    private Integer sortOrder = 0;

    @Column
    @Builder.Default
    @JsonProperty("enabled")
    private Boolean isEnabled = true;

    private LocalDateTime registrationStart;

    private LocalDateTime registrationEnd;

    @Column(length = 50)
    private String record;

    @Column(columnDefinition = "TEXT")
    @JsonProperty("description")
    private String remark;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime deletedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}

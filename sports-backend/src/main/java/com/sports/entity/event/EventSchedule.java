package com.sports.entity.event;

import jakarta.persistence.*;
import jakarta.persistence.EntityListeners;
import com.sports.config.init.MeetEntityListener;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 项目赛程编排（项目编排）—— 将比赛项目安排到具体的天/时段/场地
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EntityListeners(MeetEntityListener.class)
@Entity
@Table(name = "event_schedule", indexes = {
        @Index(name = "idx_event_schedule_event", columnList = "event_id"),
        @Index(name = "idx_event_schedule_day", columnList = "`day`")
})
public class EventSchedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属届（届隔离：每张业务表都带届字段） */
    @Column(name = "meet_id")
    private Long meetId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "event_id")
    private Event event;

    /** 第几天（1-based）；day 是 H2 保留字，反引号由 Hibernate 按方言转为对应引用符 */
    @Column(name = "`day`", nullable = false)
    private Integer day;

    /** 具体日期 yyyy-MM-dd（由 meet_schedule 的 startDate 推算） */
    @Column(length = 10)
    private String scheduleDate;

    /** 年级（赛程按年级顺序展开；不分年级时为 null） */
    @Column(length = 20)
    private String grade;

    /** 时段，如 "上午" / "下午" / "晚上" */
    @Column(length = 20)
    private String timeSlot;

    /** 开始时间 HH:mm */
    @Column(length = 8)
    private String startTime;

    /** 结束时间 HH:mm */
    @Column(length = 8)
    private String endTime;

    /** 场地 */
    @Column(length = 50)
    private String venue;

    /** 顺序（同一天时段内的先后） */
    @Column
    private Integer sortOrder;

    /** 预计用时（分钟） */
    @Column
    private Integer durationMinutes;

    /**
     * 轮次：preliminary=预赛 / final=决赛。
     * needHeats 的径赛项目第一次编排排的是预赛条目，录入预赛成绩并计算晋级后
     * 由二次编排追加独立决赛条目（day/timeSlot 同预赛、startTime 顺延）；
     * 其余项目单轮 final。旧数据为 null，展示时按 final 处理。
     */
    @Column(length = 12)
    private String round;

    @Column(columnDefinition = "TEXT")
    private String remark;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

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

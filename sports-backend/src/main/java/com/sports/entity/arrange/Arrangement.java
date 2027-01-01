package com.sports.entity.arrange;

import jakarta.persistence.*;
import jakarta.persistence.EntityListeners;
import com.sports.config.init.MeetEntityListener;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.config.migration.SqliteConstraintInitializer;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EntityListeners(MeetEntityListener.class)
@Entity
@Table(name = "arrangement",
        // ⚠️ SQLite 下 Hibernate 会丢弃该复合唯一（见 Registration 注释），由 SqliteConstraintInitializer 落地。
        uniqueConstraints = @UniqueConstraint(name = "ux_arrangement_event_athlete_round_meet",
                columnNames = {"meet_id", "event_id", "athlete_id", "round"}),
        indexes = {
                @Index(name = "idx_arrangement_event", columnList = "event_id"),
                @Index(name = "idx_arrangement_event_round_heat", columnList = "event_id, round, heat"),
                @Index(name = "idx_arrangement_heat", columnList = "heat"),
                @Index(name = "idx_arrangement_lane", columnList = "lane"),
                @Index(name = "idx_arrangement_grade", columnList = "grade"),
                @Index(name = "idx_arrangement_gender", columnList = "gender"),
                @Index(name = "idx_arrangement_round", columnList = "round")
        })
public class Arrangement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属届（届隔离：每张业务表都带届字段） */
    @Column(name = "meet_id")
    private Long meetId;

    @ManyToOne(optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @ManyToOne(optional = false)
    @JoinColumn(name = "athlete_id", nullable = false)
    private Athlete athlete;

    @Column(length = 20)
    private String grade;

    @Column(length = 1)
    private String gender;

    @Column
    private Integer heat;

    @Column
    private Integer lane;

    /**
     * 田赛出场位次：田赛（track=false，resolveLanes 返回 1 道，每人独占一组）不占道次，
     * 编排时按「组号」落库为出场顺序（1..N），使田赛也有唯一、有序的位次，
     * 而非所有运动员道次都显示 1。径赛恒为 null（以 lane 表达道次）。
     */
    @Column
    private Integer position;

    /**
     * 赛次：preliminary=预赛，final=决赛，single=直接决赛（无预赛）。
     * 仅当项目 needHeats=true 时才会出现预赛。
     */
    @Column(length = 20)
    @Builder.Default
    private String round = "final";

    /** 是否晋级下一赛次（预赛淘汰「立刻计算」的结果） */
    @Column
    @Builder.Default
    private Boolean qualified = false;

    /** 预赛名次（预赛淘汰计算时写入） */
    @Column
    private Integer prelimRank;

    /** 预赛成绩文本（如 12.34 / 1:02.5，用于淘汰计算） */
    @Column(length = 50)
    private String prelimTime;

    /** 预赛成绩（秒） */
    @Column
    private Double prelimTimeSeconds;

    /** 团体赛：所属队伍序号（同队同号） */
    @Column
    @Builder.Default
    private Integer teamNo = 0;

    @Column(nullable = false)
    @Builder.Default
    private Integer version = 1;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isManual = false;

    @Column(length = 255, nullable = true)
    private String remark;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}

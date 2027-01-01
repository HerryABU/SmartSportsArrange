package com.sports.entity.registration;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.meet.SportsMeet;
import com.sports.config.init.MeetEntityListener;
import com.sports.config.migration.SqliteConstraintInitializer;
import com.sports.config.migration.MeetBackfillInitializer;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@EntityListeners(MeetEntityListener.class)
@Table(name = "registration",
        // 复合唯一以 @UniqueConstraint 声明（H2/MySQL 由 Hibernate 自动建约束）。
        // ⚠️ SQLite 不支持 ALTER TABLE ADD CONSTRAINT，Hibernate 会静默丢弃该约束 →
        // 需靠 SqliteConstraintInitializer 用 CREATE UNIQUE INDEX 在 SQLite 上显式落地。
        uniqueConstraints = @UniqueConstraint(name = "ux_registration_athlete_event_meet",
                columnNames = {"meet_id", "athlete_id", "event_id"}),
        indexes = {
                @Index(name = "idx_registration_athlete", columnList = "athlete_id"),
                @Index(name = "idx_registration_event", columnList = "event_id"),
                @Index(name = "idx_registration_status", columnList = "status"),
                @Index(name = "idx_registration_meet", columnList = "meet_id")
        })
public class Registration {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "athlete_id", nullable = false)
    private Athlete athlete;

    @ManyToOne(optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    /** 所属届；历史数据经 MeetBackfillInitializer 回填默认届 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "meet_id")
    private SportsMeet meet;

    @Column(length = 20, nullable = false)
    @Builder.Default
    private String status = "pending";

    // ==================== 团体赛支持（表格1 的 G 列） ====================

    /** 是否团体赛报名（冗余自 event.team，便于查询） */
    @Column
    @Builder.Default
    @com.fasterxml.jackson.annotation.JsonProperty("isTeam")
    private Boolean team = false;

    /**
     * 队伍序号：同一班级在同一项目可报多支队伍（如 4×100 接力报两队），1-based。
     * 非团体赛固定为 0。
     */
    @Column
    @Builder.Default
    private Integer teamNo = 0;

    /** 队伍显示名，如"高一(1)班 1 队" */
    @Column(length = 50)
    private String teamName;

    /**
     * 团队标识号：团队项目（接力 / 集体 / 趣味）中同一班级可报多支队伍时的分组标识，
     * 如"A组"、"B组"。用于区分同一项目同一班级下的不同队伍。非团队赛为空。
     */
    @Column(length = 20)
    @com.fasterxml.jackson.annotation.JsonProperty("teamTag")
    private String teamTag;

    /** 报名来源：onsite=班主任现场报名；offline=后置导入（已报名表导入） */
    @Column(length = 20)
    @Builder.Default
    private String source = "onsite";

    @Column(nullable = true)
    private Long registeredBy;

    @Column(nullable = false)
    private LocalDateTime registrationTime;

    @Column(nullable = true)
    private LocalDateTime auditTime;

    @Column(nullable = true)
    private Long auditorId;

    @Column(length = 255, nullable = true)
    private String auditRemark;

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
        if (registrationTime == null) {
            registrationTime = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}

package com.sports.entity.result;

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
@Table(name = "result",
        // ⚠️ SQLite 下 Hibernate 会丢弃该复合唯一（见 Registration 注释），由 SqliteConstraintInitializer 落地。
        uniqueConstraints = @UniqueConstraint(name = "ux_result_event_athlete_round_meet",
                columnNames = {"meet_id", "event_id", "athlete_id", "round"}),
        indexes = {
                @Index(name = "idx_result_event", columnList = "event_id"),
                @Index(name = "idx_result_event_round", columnList = "event_id, round"),
                @Index(name = "idx_result_athlete", columnList = "athlete_id"),
                @Index(name = "idx_result_status", columnList = "status"),
                @Index(name = "idx_result_total_rank", columnList = "totalRank"),
                @Index(name = "idx_result_meet", columnList = "meet_id")
        })
public class Result {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @ManyToOne(optional = false)
    @JoinColumn(name = "athlete_id", nullable = false)
    private Athlete athlete;

    /** 所属届（第X届Y季节运动会）；历史数据经 MeetBackfillInitializer 回填默认届 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "meet_id")
    private SportsMeet meet;

    /**
     * 赛次：preliminary=预赛成绩，final=决赛成绩，single=直接决赛。
     * 预赛淘汰项目按赛次分别录成绩与排名。
     */
    @Column(length = 20)
    @Builder.Default
    private String round = "final";

    @Column
    private Integer heat;

    @Column
    private Integer lane;

    @Column(length = 50)
    private String rawTime;

    @Column(nullable = true)
    private Double timeSeconds;

    @Column(nullable = true)
    private Integer heatRank;

    @Column(nullable = true)
    private Integer totalRank;

    @Column(nullable = true)
    private Double score;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isRecord = false;

    @Column(nullable = true)
    private Double windSpeed;

    @Column(length = 20, nullable = false)
    @Builder.Default
    private String status = "valid";

    @Column(nullable = true)
    private Long enteredBy;

    @Column(nullable = false)
    private LocalDateTime enteredAt;

    @Column(nullable = true)
    private Long reviewedBy;

    @Column(nullable = true)
    private LocalDateTime reviewedAt;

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
        if (enteredAt == null) {
            enteredAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}

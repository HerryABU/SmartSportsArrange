package com.sports.entity.athlete;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import jakarta.persistence.EntityListeners;
import com.sports.config.init.MeetEntityListener;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDate;
import java.time.LocalDateTime;
import com.sports.entity.clazz.ClassInfo;
import com.sports.config.migration.UniqueConstraintMigration;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EntityListeners(MeetEntityListener.class)
@Entity
@Table(name = "athlete",
        // 唯一性必须限定在届内：顺延复制到新届时同一人/同一学号/同一身份证要在新届各存一份。
        // 旧版的单列 unique=true 会跨届冲突（MySQL/PostgreSQL 新库顺延复制直接失败），
        // 已升级的旧库由 UniqueConstraintMigration 自动迁移为含 meet_id 的复合唯一。
        uniqueConstraints = {
                @UniqueConstraint(name = "ux_athlete_meet_number", columnNames = {"meet_id", "number"}),
                @UniqueConstraint(name = "ux_athlete_meet_student_id", columnNames = {"meet_id", "student_id"}),
                @UniqueConstraint(name = "ux_athlete_meet_id_card", columnNames = {"meet_id", "id_card"})
        },
        indexes = {
        @Index(name = "idx_athlete_name", columnList = "name"),
        @Index(name = "idx_athlete_class_info_id", columnList = "class_info_id"),
        @Index(name = "idx_athlete_number", columnList = "number"),
        @Index(name = "idx_athlete_grade", columnList = "grade"),
        @Index(name = "idx_athlete_status", columnList = "status")
})
@SQLRestriction("deleted_at IS NULL")
public class Athlete {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属届（届隔离：每张业务表都带届字段） */
    @Column(name = "meet_id")
    private Long meetId;

    @Column(length = 50, nullable = false)
    private String name;

    @Column(length = 1)
    private String gender;

    /**
     * 入学时年级（基准年级，如「高一」）。当前届下的「当前年级」由
     * {@link com.sports.common.util.GradeMeetUtil#currentGradeDisplay} 依据入学年份与届年份递归推导
     * （自然升级），本列只存基准，不做逐年变更。
     */
    @Column(length = 20)
    private String grade;

    /** 入学年份（如 2025），与毕业年份共同构成入毕年份码（20252028） */
    @Column
    private Integer enrollYear;

    /** 毕业年份（如 2028） */
    @Column
    private Integer graduateYear;

    /** 是否毕业生：当前届年份 ≥ 毕业年份时由升级/毕业处理置位（见 MeetMaintenanceService） */
    @Column(nullable = false)
    @Builder.Default
    private Boolean graduated = false;

    // ==================== 瞬态展示字段（不落库，由 AthleteService 按当前届注入） ====================

    /** 当前届下的「当前年级」（入学基准年级 + 自然升级递归推导） */
    @Transient
    private String currentGrade;

    /** 入毕年份码：如 20252028 */
    @Transient
    private String yearCode;

    /** 校验号：第X届Y季节运动会-年份码-年级[-学号]，跨届身份对齐用 */
    @Transient
    private String checkNo;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "class_info_id")
    private ClassInfo classInfo;

    /**
     * 仅用于接口入参：允许前端<b>直接输入班级名称</b>（不必先建班级或选 id）。
     * 服务层按名称解析，缺失时按 (年级, 班级) 自动创建 ClassInfo。不落库为列。
     */
    @Transient
    @JsonProperty("classNameInput")
    private String classNameInput;

    @Column(length = 20)
    private String number;

    @Column(length = 50)
    @JsonProperty("studentNo")
    private String studentId;

    /**
     * 班级名称（序列化用，前端表格直接取 className，避免懒加载 classInfo 为 null）
     */
    @JsonProperty("className")
    public String getClassName() {
        if (classInfo == null) return null;
        try {
            return classInfo.getName();
        } catch (Exception e) {
            return null;
        }
    }

    @Column(length = 18)
    private String idCard;

    private LocalDate birthDate;

    @Column(length = 50)
    private String emergencyContact;

    @Column(length = 20)
    private String emergencyPhone;

    @Column(columnDefinition = "TEXT")
    private String healthStatus;

    @Column(length = 255)
    private String photo;

    @Column(length = 20)
    @Builder.Default
    private String status = "normal";

    @Column(columnDefinition = "TEXT")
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
package com.sports.entity.clazz;

import jakarta.persistence.*;
import jakarta.persistence.EntityListeners;
import com.sports.config.init.MeetEntityListener;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;
import com.sports.entity.user.User;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EntityListeners(MeetEntityListener.class)
@Entity
@Table(name = "class_info",
        // 届内唯一（非全校唯一）：顺延复制到新届时同名/同编码班级要在新届各存一份
        uniqueConstraints = {
                @UniqueConstraint(name = "ux_class_meet_name", columnNames = {"meet_id", "name"}),
                @UniqueConstraint(name = "ux_class_meet_code", columnNames = {"meet_id", "code"})
        })
@SQLRestriction("deleted_at IS NULL")
public class ClassInfo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属届（届隔离：每张业务表都带届字段） */
    @Column(name = "meet_id")
    private Long meetId;

    @Column(length = 50)
    private String name;

    @Column(length = 20)
    private String grade;

    @Column
    @Builder.Default
    private Integer gradeOrder = 0;

    @Column(name = "class_order")
    @Builder.Default
    private Integer classOrder = 0;

    @Column(length = 20)
    private String code;

    @Column(length = 50)
    private String teacherName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "teacher_user_id")
    private User teacherUser;

    @Column(length = 20)
    private String phone;

    @Column
    @Builder.Default
    private Integer studentCount = 0;

    @Column
    @Builder.Default
    private Boolean isParticipating = true;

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

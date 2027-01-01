package com.sports.entity.user;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "sys_user", indexes = {
        @Index(name = "idx_user_username", columnList = "username"),
        @Index(name = "idx_user_role", columnList = "role"),
        @Index(name = "idx_user_status", columnList = "status")
})
@SQLRestriction("deleted_at IS NULL")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 50, unique = true, nullable = false)
    private String username;

    @Column(length = 255, nullable = false)
    private String password;

    @Column(length = 20)
    @Builder.Default
    private String role = "ROLE_VIEWER";

    @Column(length = 50)
    private String name;

    @Column(length = 20)
    private String phone;

    @Column(length = 255)
    private String avatar;

    private LocalDateTime lastLogin;

    @Column(length = 20)
    @Builder.Default
    private String status = "active";

    /** SaaS 组织 ID；单机构模式下为 null */
    private Long orgId;

    /** SaaS 组织代码（冗余便于查询与展示） */
    @Column(length = 64)
    private String orgCode;

    /** 组织代码（区组织代码），与 saas_organization.region_code 对应 */
    @Column(length = 64)
    private String regionCode;

    /** 单位代码，与 saas_organization.unit_code 对应 */
    @Column(length = 64)
    private String unitCode;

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

package com.sports.saas.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

/**
 * 三级租户组织：服务器管理员 / 地区管理员 / 单位管理员。
 *
 * <p>code 是登录时填写的「区组织代码 / 单位代码」；parentId 指向上级地区或服务器。
 * status=ACTIVE 才允许该组织下的管理员与成员登录。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "saas_organization", uniqueConstraints = {
        @UniqueConstraint(name = "ux_saas_org_code", columnNames = {"code"})
}, indexes = {
        @Index(name = "idx_saas_org_parent", columnList = "parent_id"),
        @Index(name = "idx_saas_org_level", columnList = "level"),
        @Index(name = "idx_saas_org_status", columnList = "status")
})
@SQLRestriction("deleted_at IS NULL")
public class SaasOrganization {

    public static final String LEVEL_SERVER = "SERVER";
    public static final String LEVEL_REGION = "REGION";
    public static final String LEVEL_UNIT = "UNIT";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_REJECTED = "REJECTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 组织代码（全局唯一，登录时输入） */
    @Column(length = 64, nullable = false)
    private String code;

    @Column(length = 128, nullable = false)
    private String name;

    /** SERVER / REGION / UNIT */
    @Column(length = 20, nullable = false)
    private String level;

    /** 上级组织 ID；SERVER 为 null */
    private Long parentId;

    /** 上级组织代码（冗余便于展示，登录校验以 parentId 为准） */
    @Column(length = 64)
    private String parentCode;

    /** 组织代码（区组织代码）：REGION 行等于 code，UNIT 行等于所属上级地区 code */
    @Column(length = 64)
    private String regionCode;

    /** 单位代码：UNIT 行等于 code，SERVER / REGION 行为空 */
    @Column(length = 64)
    private String unitCode;

    /** 该地区是否举办联赛（大型跨单位运动会） */
    @Column(nullable = false)
    @Builder.Default
    private Boolean leagueEnabled = false;

    /** 联赛对应的当前届 ID（开启联赛编排后写入） */
    private Long leagueMeetId;

    @Column(length = 20)
    @Builder.Default
    private String status = STATUS_PENDING;

    @Column(length = 100)
    private String contact;

    @Column(length = 500)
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

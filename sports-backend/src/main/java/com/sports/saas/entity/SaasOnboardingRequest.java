package com.sports.saas.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

/** 地区组织入驻上传既有同软件数据库压缩包的扫描与审核记录。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "saas_onboarding_request", indexes = {
        @Index(name = "idx_saas_onboarding_status", columnList = "status"),
        @Index(name = "idx_saas_onboarding_org", columnList = "organization_code")
})
@SQLRestriction("deleted_at IS NULL")
public class SaasOnboardingRequest {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64)
    private String organizationCode;

    @Column(length = 128)
    private String organizationName;

    @Column(length = 100)
    private String contact;

    @Column(length = 255)
    private String originalName;

    /** 暂存压缩包路径 */
    @Column(length = 512)
    private String stagingPath;

    /** 审核通过后的受控归档路径 */
    @Column(length = 512)
    private String archivePath;

    @Column(length = 20)
    @Builder.Default
    private String status = STATUS_PENDING;

    /** 安全扫描摘要（JSON） */
    @Column(length = 4000)
    private String scanSummary;

    @Column(length = 500)
    private String rejectReason;

    @Column(length = 50)
    private String reviewedBy;

    private LocalDateTime reviewedAt;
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

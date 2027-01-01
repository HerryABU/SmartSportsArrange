package com.sports.saas.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

/**
 * 地区组织申请导出全部内容（数据库 + 日志目录归档）的审核与产物记录。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "saas_export_request", indexes = {
        @Index(name = "idx_saas_export_org", columnList = "organization_id"),
        @Index(name = "idx_saas_export_status", columnList = "status"),
        @Index(name = "idx_saas_export_expires", columnList = "expires_at")
})
@SQLRestriction("deleted_at IS NULL")
public class SaasExportRequest {

    public static final String FORMAT_SQLITE = "SQLITE";
    public static final String FORMAT_MYSQL = "MYSQL";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_GENERATING = "GENERATING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_EXPIRED = "EXPIRED";
    public static final String STATUS_FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long organizationId;

    @Column(length = 64)
    private String organizationCode;

    @Column(length = 128)
    private String organizationName;

    /** SQLITE / MYSQL */
    @Column(length = 20)
    private String format;

    @Column(length = 20)
    @Builder.Default
    private String status = STATUS_PENDING;

    /** 申请的老师/地区管理员账号 */
    @Column(length = 50)
    private String requestedBy;

    /** 审核人账号 */
    @Column(length = 50)
    private String reviewedBy;

    @Column(length = 500)
    private String rejectReason;

    /** 生成的 zip 绝对路径 */
    @Column(length = 512)
    private String archivePath;

    @Column(length = 255)
    private String archiveName;

    private Long archiveSize;

    /** 日志归档目录清单（JSON 文本） */
    @Column(length = 4000)
    private String logManifest;

    private LocalDateTime expiresAt;
    private LocalDateTime reviewedAt;
    private LocalDateTime downloadedAt;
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

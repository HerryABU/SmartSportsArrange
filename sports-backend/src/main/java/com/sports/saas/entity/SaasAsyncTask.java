package com.sports.saas.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * SaaS 异步任务记录：导出包生成、入驻包扫描与归档等耗时操作的状态跟踪。
 *
 * <p>服务器管理员总览与操作页通过任务列表实时查看 PENDING / RUNNING / SUCCESS / FAILED
 * 与进度、耗时、结果路径，避免长请求阻塞 HTTP 线程。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "saas_async_task", indexes = {
        @Index(name = "idx_saas_task_status", columnList = "status"),
        @Index(name = "idx_saas_task_ref", columnList = "ref_id")
})
public class SaasAsyncTask {

    public static final String TYPE_EXPORT_GENERATE = "EXPORT_GENERATE";
    public static final String TYPE_ONBOARDING_SCAN = "ONBOARDING_SCAN";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 任务类型 */
    @Column(length = 40, nullable = false)
    private String taskType;

    /** 关联业务单据 ID（导出申请 / 入驻申请） */
    private Long refId;

    @Column(length = 64)
    private String organizationCode;

    @Column(length = 20, nullable = false)
    @Builder.Default
    private String status = STATUS_PENDING;

    @Builder.Default
    private Integer progress = 0;

    @Column(length = 500)
    private String message;

    @Column(length = 500)
    private String resultPath;

    @Column(length = 50)
    private String createdBy;

    private LocalDateTime createdAt;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}

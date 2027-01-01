package com.sports.saas.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * SaaS 租户模式配置。
 *
 * <p>{@code enabled=false}（默认）时全部 SaaS 入口与校验关闭，
 * 登录页与业务行为与原版单机构部署完全一致；单位/个人部署只需保持该开关为 false。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "sports.saas")
public class SaasProperties {

    /** 是否开启三级租户与地区导入导出能力 */
    private boolean enabled = false;

    /** 服务器管理员根组织编码 */
    private String serverCode = "SERVER";

    /** 导出压缩包有效期（天） */
    private int exportTtlDays = 14;

    /** 导出归档根目录 */
    private String exportDir = "./data/saas/exports";

    /** 入驻上传暂存根目录 */
    private String uploadDir = "./data/saas/uploads";

    /** 日志归档根目录（参考 nvs logarchive 分层） */
    private String logArchiveDir = "./data/saas/logs";

    /** 入驻上传压缩包最大字节数（默认 100MB） */
    private long uploadMaxBytes = 100L * 1024 * 1024;

    /** 压缩包内允许的最大解压总字节数（防压缩炸弹，默认 300MB） */
    private long unpackMaxBytes = 300L * 1024 * 1024;

    /** 压缩包内最大文件数 */
    private int maxEntries = 2000;

    /** 外部防病毒扫描命令（可选，形如 "clamscan --infected --no-summary {file}"；留空则仅做结构/签名校验） */
    private String antivirusCommand = "";

    /** 允许入驻写入的目标数据库类型（逗号分隔，默认 mysql,postgres；sqlite 明确禁止） */
    private String onboardingDbTypes = "mysql,postgres";
}

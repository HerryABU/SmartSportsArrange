package com.sports.llm.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 大语言模型默认配置（application.yml 中 sports.llm.*）。
 *
 * <p>管理员可在「系统设置 → AI 助手」覆盖 baseUrl / apiKey / model / enabled，
 * 覆盖值持久化在 system_config(llm_config)，本类仅作为缺省值与回退。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "sports.llm")
public class LlmProperties {

    /** 总开关：false 时不调用外部模型，前端置灰 */
    private boolean enabled = false;
    /** OpenAI 兼容端点根地址，如 https://api.deepseek.com/v1、http://127.0.0.1:11434/v1 */
    private String baseUrl = "http://127.0.0.1:11434/v1";
    private String apiKey = "";
    private String model = "qwen2.5:7b";
    private double temperature = 0.3;
    private int maxTokens = 4096;
    private int timeoutSeconds = 120;
    /** Excel 上下文最多读取的行数（防大表撑爆上下文） */
    private int excelMaxRows = 80;
}

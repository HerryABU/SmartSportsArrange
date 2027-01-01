package com.sports.llm.config;

import com.sports.common.web.BusinessException;
import com.sports.entity.system.SystemConfig;
import com.sports.repository.system.SystemConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 大模型连接配置：YAML 默认值 + 管理后台覆盖值（system_config）。
 *
 * <p>apiKey 在状态查询中一律脱敏返回，绝不回明文。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmConfigService {

    public static final String CONFIG_KEY = "llm_config";

    private final SystemConfigRepository configRepository;
    private final LlmProperties defaults;
    private final ObjectMapper objectMapper;

    /** 生效配置（已合并覆盖值） */
    public LlmSettings effective() {
        LlmSettings s = new LlmSettings();
        s.setEnabled(defaults.isEnabled());
        s.setBaseUrl(defaults.getBaseUrl());
        s.setApiKey(defaults.getApiKey());
        s.setModel(defaults.getModel());
        s.setTemperature(defaults.getTemperature());
        s.setMaxTokens(defaults.getMaxTokens());
        s.setTimeoutSeconds(defaults.getTimeoutSeconds());
        s.setExcelMaxRows(defaults.getExcelMaxRows());
        SystemConfig row = configRepository.findByConfigKey(CONFIG_KEY).orElse(null);
        if (row != null && row.getConfigValue() != null && !row.getConfigValue().isBlank()) {
            try {
                Map<String, Object> m = objectMapper.readValue(row.getConfigValue(), Map.class);
                if (m.containsKey("enabled") && m.get("enabled") != null) s.setEnabled(bool(m.get("enabled")));
                if (m.get("baseUrl") instanceof String v && !v.isBlank()) s.setBaseUrl(v.trim());
                if (m.get("apiKey") instanceof String v && !v.isBlank()) s.setApiKey(v.trim());
                if (m.get("model") instanceof String v && !v.isBlank()) s.setModel(v.trim());
                if (m.get("temperature") != null) s.setTemperature(num(m.get("temperature"), s.getTemperature()));
                if (m.get("maxTokens") != null) s.setMaxTokens((int) num(m.get("maxTokens"), s.getMaxTokens()));
                if (m.get("timeoutSeconds") != null) s.setTimeoutSeconds((int) num(m.get("timeoutSeconds"), s.getTimeoutSeconds()));
                if (m.get("excelMaxRows") != null) s.setExcelMaxRows((int) num(m.get("excelMaxRows"), s.getExcelMaxRows()));
            } catch (Exception e) {
                log.warn("解析 llm_config 失败，使用 YAML 默认值: {}", e.toString());
            }
        }
        return s;
    }

    /** 对外状态（脱敏） */
    public Map<String, Object> status() {
        LlmSettings s = effective();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", s.isEnabled());
        out.put("configured", s.isEnabled() && s.getBaseUrl() != null && !s.getBaseUrl().isBlank()
                && s.getModel() != null && !s.getModel().isBlank());
        out.put("baseUrl", s.getBaseUrl());
        out.put("model", s.getModel());
        out.put("apiKeySet", s.getApiKey() != null && !s.getApiKey().isBlank());
        out.put("apiKeyMasked", mask(s.getApiKey()));
        out.put("temperature", s.getTemperature());
        out.put("maxTokens", s.getMaxTokens());
        out.put("timeoutSeconds", s.getTimeoutSeconds());
        out.put("excelMaxRows", s.getExcelMaxRows());
        return out;
    }

    /** 管理员保存覆盖配置（apiKey 留空表示沿用已保存值） */
    @Transactional
    public Map<String, Object> save(Map<String, Object> body) {
        LlmSettings s = effective();
        if (body.containsKey("enabled")) s.setEnabled(bool(body.get("enabled")));
        if (body.get("baseUrl") instanceof String v && !v.isBlank()) s.setBaseUrl(v.trim());
        if (body.get("apiKey") instanceof String v && !v.isBlank()) s.setApiKey(v.trim());
        if (body.get("model") instanceof String v && !v.isBlank()) s.setModel(v.trim());
        if (body.get("temperature") != null) s.setTemperature(num(body.get("temperature"), s.getTemperature()));
        if (body.get("maxTokens") != null) s.setMaxTokens((int) num(body.get("maxTokens"), s.getMaxTokens()));
        if (body.get("timeoutSeconds") != null) s.setTimeoutSeconds((int) num(body.get("timeoutSeconds"), s.getTimeoutSeconds()));
        if (body.get("excelMaxRows") != null) s.setExcelMaxRows((int) num(body.get("excelMaxRows"), s.getExcelMaxRows()));
        if (s.getBaseUrl() == null || !s.getBaseUrl().startsWith("http")) {
            throw BusinessException.badRequest("接口地址必须以 http:// 或 https:// 开头");
        }
        Map<String, Object> toSave = new LinkedHashMap<>();
        toSave.put("enabled", s.isEnabled());
        toSave.put("baseUrl", s.getBaseUrl());
        toSave.put("apiKey", s.getApiKey());
        toSave.put("model", s.getModel());
        toSave.put("temperature", s.getTemperature());
        toSave.put("maxTokens", s.getMaxTokens());
        toSave.put("timeoutSeconds", s.getTimeoutSeconds());
        toSave.put("excelMaxRows", s.getExcelMaxRows());
        try {
            SystemConfig row = configRepository.findByConfigKey(CONFIG_KEY)
                    .orElse(SystemConfig.builder().configKey(CONFIG_KEY).build());
            row.setConfigValue(objectMapper.writeValueAsString(toSave));
            row.setConfigType("json");
            row.setDescription("大语言模型连接配置");
            configRepository.save(row);
        } catch (Exception e) {
            throw new RuntimeException("保存大模型配置失败: " + e.getMessage(), e);
        }
        return status();
    }

    private static String mask(String key) {
        if (key == null || key.isBlank()) return "";
        int n = key.length();
        return n <= 6 ? "***" : key.substring(0, 3) + "***" + key.substring(n - 3);
    }

    private static boolean bool(Object v) {
        return v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v));
    }

    private static double num(Object v, double def) {
        try { return Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return def; }
    }

    /** 生效配置值对象 */
    public static class LlmSettings {
        private boolean enabled;
        private String baseUrl;
        private String apiKey;
        private String model;
        private double temperature;
        private int maxTokens;
        private int timeoutSeconds;
        private int excelMaxRows;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { baseUrl = v; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { apiKey = v; }
        public String getModel() { return model; }
        public void setModel(String v) { model = v; }
        public double getTemperature() { return temperature; }
        public void setTemperature(double v) { temperature = v; }
        public int getMaxTokens() { return maxTokens; }
        public void setMaxTokens(int v) { maxTokens = v; }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int v) { timeoutSeconds = v; }
        public int getExcelMaxRows() { return excelMaxRows; }
        public void setExcelMaxRows(int v) { excelMaxRows = v; }
    }
}

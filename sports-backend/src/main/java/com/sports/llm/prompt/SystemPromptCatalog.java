package com.sports.llm.prompt;

import com.sports.common.web.BusinessException;
import com.sports.entity.system.SystemConfig;
import com.sports.repository.system.SystemConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 系统提示词目录：内置版本化模板（resources/prompts/*.md）+ 管理后台自定义覆盖。
 *
 * <p>提示词不写死在 Java 代码里，后期调整只需改 Markdown 或在界面保存，
 * 满足「便于后期维护」的要求。</p>
 */
@Component
@RequiredArgsConstructor
public class SystemPromptCatalog {

    public static final String SCENE_SCHEDULE = "schedule-assist";
    public static final String SCENE_BROCHURE = "brochure-edit";
    public static final String SCENE_GENERAL = "general";
    public static final Set<String> SCENES = Set.of(SCENE_SCHEDULE, SCENE_BROCHURE, SCENE_GENERAL);

    private final SystemConfigRepository configRepository;

    public static String keyOf(String scene) {
        return "llm_prompt_" + scene;
    }

    /** 当前生效的提示词（自定义优先，缺省读内置模板） */
    public String prompt(String scene) {
        String s = normalizeScene(scene);
        SystemConfig custom = configRepository.findByConfigKey(keyOf(s)).orElse(null);
        if (custom != null && custom.getConfigValue() != null && !custom.getConfigValue().isBlank()) {
            return custom.getConfigValue();
        }
        return builtin(s);
    }

    /** 内置模板原文 */
    public String builtin(String scene) {
        String s = normalizeScene(scene);
        try {
            ClassPathResource res = new ClassPathResource("prompts/" + s + ".md");
            return res.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("内置提示词模板缺失: prompts/" + s + ".md", e);
        }
    }

    /** 所有场景的提示词及来源（供管理页面展示与编辑） */
    public Map<String, Object> all() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String s : new String[]{SCENE_SCHEDULE, SCENE_BROCHURE, SCENE_GENERAL}) {
            SystemConfig custom = configRepository.findByConfigKey(keyOf(s)).orElse(null);
            boolean overridden = custom != null && custom.getConfigValue() != null
                    && !custom.getConfigValue().isBlank();
            out.put(s, Map.of(
                    "prompt", overridden ? custom.getConfigValue() : builtin(s),
                    "builtin", builtin(s),
                    "customized", overridden));
        }
        return out;
    }

    /** 保存自定义提示词；传空字符串恢复内置模板 */
    public Map<String, Object> save(String scene, String content) {
        String s = normalizeScene(scene);
        SystemConfig row = configRepository.findByConfigKey(keyOf(s))
                .orElse(SystemConfig.builder().configKey(keyOf(s)).build());
        row.setConfigValue(content == null || content.isBlank() ? null : content);
        row.setConfigType("text");
        row.setDescription("大模型系统提示词：" + s);
        configRepository.save(row);
        return Map.of("scene", s, "customized", row.getConfigValue() != null,
                "prompt", row.getConfigValue() == null ? builtin(s) : row.getConfigValue());
    }

    private static String normalizeScene(String scene) {
        if (scene == null || !SCENES.contains(scene)) {
            throw BusinessException.badRequest("未知提示词场景: " + scene);
        }
        return scene;
    }
}

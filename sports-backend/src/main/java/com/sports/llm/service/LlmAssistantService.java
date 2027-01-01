package com.sports.llm.service;

import com.sports.common.web.BusinessException;
import com.sports.llm.client.OpenAiChatClient;
import com.sports.llm.config.LlmConfigService;
import com.sports.llm.config.LlmConfigService.LlmSettings;
import com.sports.llm.context.ExcelContextParser;
import com.sports.llm.context.ScheduleContextBuilder;
import com.sports.llm.prompt.SystemPromptCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.function.Consumer;

/**
 * 大模型辅助编排 / 秩序册改写门面。
 *
 * <p>把「系统提示词 + 业务上下文 + Excel 上下文 + 用户问题」组装成一次流式对话，
 * 不做任何隐式数据库写入；模型未启用或不可达时抛出可读错误，由前端展示。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmAssistantService {

    private final LlmConfigService configService;
    private final OpenAiChatClient chatClient;
    private final SystemPromptCatalog promptCatalog;
    private final ScheduleContextBuilder contextBuilder;
    private final ExcelContextParser excelParser;

    public void stream(String scene, String question, String extraContext,
                       MultipartFile excel, Consumer<String> onDelta) {
        LlmSettings cfg = configService.effective();
        if (!cfg.isEnabled()) {
            throw BusinessException.badRequest("AI 助手未启用，请先在「系统设置 → AI 助手」配置模型地址与模型名");
        }
        if (question == null || question.isBlank()) {
            throw BusinessException.badRequest("请输入要咨询或改写的内容");
        }
        String s = normalizeScene(scene);
        String systemPrompt = promptCatalog.prompt(s);
        StringBuilder user = new StringBuilder();
        user.append("## 用户问题\n").append(question.trim()).append("\n\n");
        if (extraContext != null && !extraContext.isBlank()) {
            user.append("## 补充上下文\n").append(extraContext.trim()).append("\n\n");
        }
        if (excel != null && !excel.isEmpty()) {
            user.append(excelParser.parse(excel, cfg.getExcelMaxRows())).append("\n\n");
        }
        switch (s) {
            case SystemPromptCatalog.SCENE_SCHEDULE -> user.append(contextBuilder.scheduleContext());
            case SystemPromptCatalog.SCENE_BROCHURE -> user.append(contextBuilder.brochureContext());
            default -> { }
        }
        log.info("AI 助手流式请求: scene={}, model={}, promptChars={}", s, cfg.getModel(), user.length());
        chatClient.stream(cfg, systemPrompt, user.toString(), onDelta);
    }

    private static String normalizeScene(String scene) {
        if (scene == null || scene.isBlank()) return SystemPromptCatalog.SCENE_GENERAL;
        if (!SystemPromptCatalog.SCENES.contains(scene)) {
            throw BusinessException.badRequest("未知助手场景: " + scene);
        }
        return scene;
    }
}

package com.sports.llm.controller;

import com.sports.common.web.ApiResponse;
import com.sports.common.web.BusinessException;
import com.sports.llm.config.LlmConfigService;
import com.sports.llm.markdown.MarkdownWordConverter;
import com.sports.llm.prompt.SystemPromptCatalog;
import com.sports.llm.service.LlmAssistantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 大语言模型辅助编排 / 秩序册改写 / Markdown 转 Word 接口。
 *
 * <p>流式接口采用 SSE（{@code text/event-stream}），每条增量形如
 * {@code data: {"delta":"..."}\n\n}，结束时发 {@code data: {"event":"done"}\n\n}。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/llm")
@RequiredArgsConstructor
@Tag(name = "大语言模型助手", description = "流式辅助编排 / 秩序册改写 / 提示词管理 / Markdown 转 Word")
public class LlmAssistantController {

    private final LlmAssistantService assistantService;
    private final LlmConfigService configService;
    private final SystemPromptCatalog promptCatalog;
    private final MarkdownWordConverter markdownWordConverter;
    private final ObjectMapper objectMapper;

    @GetMapping("/status")
    @Operation(summary = "查询 AI 助手配置状态（密钥脱敏）")
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.success(configService.status());
    }

    @PutMapping("/config")
    @Operation(summary = "保存 AI 助手连接配置（仅超管）")
    public ApiResponse<Map<String, Object>> saveConfig(@RequestBody Map<String, Object> body) {
        return ApiResponse.success("配置已保存", configService.save(body));
    }

    @GetMapping("/prompts")
    @Operation(summary = "查询全部系统提示词模板与自定义覆盖")
    public ApiResponse<Map<String, Object>> prompts() {
        return ApiResponse.success(promptCatalog.all());
    }

    @PutMapping("/prompts/{scene}")
    @Operation(summary = "保存指定场景系统提示词，空内容恢复内置模板（仅超管）")
    public ApiResponse<Map<String, Object>> savePrompt(@PathVariable String scene,
                                                       @RequestBody Map<String, Object> body) {
        Object prompt = body == null ? null : body.get("prompt");
        return ApiResponse.success("提示词已保存",
                promptCatalog.save(scene, prompt == null ? "" : String.valueOf(prompt)));
    }

    /** 流式辅助：支持 multipart 上传 Excel 作为上下文 */
    @PostMapping(value = "/assist", consumes = "multipart/form-data", produces = "text/event-stream;charset=UTF-8")
    @Operation(summary = "流式 AI 辅助（Excel 上下文 + SSE Markdown 输出）")
    public void assist(@RequestParam(defaultValue = "general") String scene,
                       @RequestParam String question,
                       @RequestParam(required = false) String extraContext,
                       @RequestPart(required = false) MultipartFile excel,
                       HttpServletResponse response) throws IOException {
        // 先做同步校验，避免在响应头已提交后才抛业务异常
        configService.effective();
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        response.setCharacterEncoding("utf-8");
        OutputStream out = response.getOutputStream();
        try {
            assistantService.stream(scene, question, extraContext, excel, delta -> {
                try {
                    writeEvent(out, Map.of("delta", delta));
                } catch (IOException e) {
                    throw new RuntimeException("流式输出中断", e);
                }
            });
            writeEvent(out, Map.of("event", "done"));
        } catch (Exception e) {
            log.warn("AI 流式请求失败: {}", e.toString());
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            try {
                writeEvent(out, Map.of("event", "error", "message", msg));
            } catch (Exception ignored) {
                // 客户端已断开
            }
        } finally {
            out.flush();
        }
    }

    /** 把大模型输出的 Markdown（或手工编辑的 Markdown）转成 Word 下载 */
    @PostMapping("/markdown-to-word")
    @Operation(summary = "Markdown 转 Word（.docx），用于秩序册章节与 AI 辅助稿导出")
    public void markdownToWord(@RequestBody Map<String, String> body, HttpServletResponse response) throws IOException {
        String markdown = body == null ? "" : body.getOrDefault("markdown", "");
        String title = body == null ? "AI 辅助文档" : body.getOrDefault("title", "AI 辅助文档");
        byte[] docx = markdownWordConverter.toDocx(markdown, title);
        String fileName = cleanFileName(title) + "_"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".docx";
        String enc = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        response.setCharacterEncoding("utf-8");
        response.setHeader("Content-Disposition", "attachment;filename=" + enc + ";filename*=UTF-8''" + enc);
        response.setContentLength(docx.length);
        try (OutputStream out = response.getOutputStream()) {
            out.write(docx);
            out.flush();
        }
    }

    private void writeEvent(OutputStream out, Map<String, Object> payload) throws IOException {
        out.write(("data: " + objectMapper.writeValueAsString(payload) + "\n\n")
                .getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String cleanFileName(String s) {
        return (s == null || s.isBlank() ? "AI辅助文档" : s)
                .replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
    }
}

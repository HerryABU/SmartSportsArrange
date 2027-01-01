package com.sports.llm.client;

import com.sports.llm.config.LlmConfigService.LlmSettings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * OpenAI 兼容 Chat Completions 流式客户端（SSE）。
 *
 * <p>兼容 DeepSeek / Qwen / OpenAI / Ollama / vLLM / One-API 等任意提供
 * {@code /chat/completions} 且支持 {@code stream=true} 的服务。逐块回调模型增量文本，
 * 不把整段回答攒在内存里，前端可边生成边渲染 Markdown。</p>
 */
@Slf4j
@Component
public class OpenAiChatClient {

    private final ObjectMapper objectMapper;

    public OpenAiChatClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 流式对话；成功时每收到一个 delta 调用一次 {@code onDelta}。
     *
     * @throws IllegalStateException 服务不可达 / 返回非 2xx / 无有效响应体
     */
    public void stream(LlmSettings cfg, String systemPrompt, String userPrompt, Consumer<String> onDelta) {
        String url = normalizeEndpoint(cfg.getBaseUrl());
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.add(Map.of("role", "user", "content", userPrompt));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.getModel());
        body.put("messages", messages);
        body.put("stream", true);
        body.put("temperature", cfg.getTemperature());
        body.put("max_tokens", cfg.getMaxTokens());
        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException("序列化模型请求失败: " + e.getMessage(), e);
        }
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(15, Math.max(3, cfg.getTimeoutSeconds()))))
                .build();
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(Math.max(20, cfg.getTimeoutSeconds())))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream");
        if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
            reqBuilder.header("Authorization", "Bearer " + cfg.getApiKey());
        }
        HttpRequest req = reqBuilder.POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build();

        try {
            HttpResponse<java.io.InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                String err = new String(resp.body().readAllBytes(), StandardCharsets.UTF_8);
                throw new IllegalStateException("模型服务返回 HTTP " + resp.statusCode()
                        + "：" + (err.length() > 300 ? err.substring(0, 300) : err));
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                String line;
                boolean gotDelta = false;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) continue;
                    try {
                        JsonNode node = objectMapper.readTree(data);
                        JsonNode choices = node.get("choices");
                        if (choices == null || !choices.isArray() || choices.isEmpty()) {
                            JsonNode error = node.get("error");
                            if (error != null) {
                                throw new IllegalStateException("模型返回错误: " + error.toString());
                            }
                            continue;
                        }
                        JsonNode delta = choices.get(0).get("delta");
                        if (delta == null) delta = choices.get(0).get("message");
                        JsonNode content = delta == null ? null : delta.get("content");
                        if (content != null && content.isString() && !content.asString().isEmpty()) {
                            gotDelta = true;
                            onDelta.accept(content.asString());
                        }
                    } catch (IllegalStateException e) {
                        throw e;
                    } catch (Exception e) {
                        log.debug("忽略无法解析的 SSE 片段: {}", data.substring(0, Math.min(120, data.length())));
                    }
                }
                if (!gotDelta) {
                    throw new IllegalStateException("模型服务未返回任何文本增量，请检查模型名称与接口兼容性");
                }
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("连接大模型失败: " + e.getMessage(), e);
        }
    }

    /** 规范化 baseUrl → Chat Completions 完整地址 */
    public static String normalizeEndpoint(String baseUrl) {
        String b = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        if (b.endsWith("/chat/completions")) return b;
        return b + "/chat/completions";
    }
}

package com.sports.llm.client;

import com.sports.llm.config.LlmConfigService.LlmSettings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 OpenAI 兼容 SSE 流式解析与端点规范化。 */
class OpenAiChatClientTest {

    @Test
    void streamsDeltaChunksAndStopsAtDone() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", ex -> {
            byte[] body = ex.getRequestBody().readAllBytes();
            String req = new String(body, StandardCharsets.UTF_8);
            if (!req.contains("\"stream\":true")) {
                ex.sendResponseHeaders(400, -1);
                ex.close();
                return;
            }
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            try (OutputStream out = ex.getResponseBody()) {
                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"排\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"程建议\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        });
        server.start();
        try {
            LlmSettings cfg = new LlmSettings();
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            cfg.setModel("test-model");
            cfg.setApiKey("sk-test");
            cfg.setTemperature(0.3);
            cfg.setMaxTokens(128);
            cfg.setTimeoutSeconds(10);
            List<String> deltas = new ArrayList<>();
            new OpenAiChatClient(new ObjectMapper()).stream(cfg, "system", "question", deltas::add);
            assertEquals(List.of("排", "程建议"), deltas);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reportsHttpErrorReadably() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", ex -> {
            ex.sendResponseHeaders(401, -1);
            ex.close();
        });
        server.start();
        try {
            LlmSettings cfg = new LlmSettings();
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            cfg.setModel("test-model");
            cfg.setApiKey("bad");
            cfg.setTimeoutSeconds(10);
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> new OpenAiChatClient(new ObjectMapper()).stream(cfg, "s", "q", d -> { }));
            assertTrue(ex.getMessage().contains("401"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void normalizesEndpoint() {
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                OpenAiChatClient.normalizeEndpoint("https://api.deepseek.com/v1/"));
        assertEquals("http://127.0.0.1:11434/v1/chat/completions",
                OpenAiChatClient.normalizeEndpoint("http://127.0.0.1:11434/v1/chat/completions"));
    }
}

package com.sports.llm.markdown;

import com.sports.service.export.WordOrderBookService;
import com.sports.service.export.orderbook.document.OrderBookDoc;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Markdown → Word(.docx) 转换器（零 Apache POI 依赖）。
 *
 * <p>先把 Markdown 解析为秩序册共用的 {@link OrderBookDoc} 文档模型，
 * 再交给 {@link WordOrderBookService#buildFromDoc} 复用同一套 OOXML 打包与渲染。
 * 支持标题、段落、有序/无序列表、表格、引用与代码围栏，兼容大模型流式输出。</p>
 */
@Component
@RequiredArgsConstructor
public class MarkdownWordConverter {

    private final WordOrderBookService wordOrderBookService;

    public byte[] toDocx(String markdown, String title) {
        return wordOrderBookService.buildFromDoc(toDoc(markdown, title));
    }

    /** 解析为文档模型（可单测验证结构，不依赖 HTTP） */
    public OrderBookDoc toDoc(String markdown, String title) {
        String safeTitle = title == null || title.isBlank() ? "AI 辅助文档" : title.trim();
        OrderBookDoc doc = new OrderBookDoc(new OrderBookDoc.Meta(
                safeTitle, "", "", "", java.time.LocalDateTime.now().toString()));
        doc.h1(safeTitle);
        if (markdown == null || markdown.isBlank()) {
            doc.empty("（暂无内容）");
            return doc;
        }
        String[] lines = markdown.replace("\r\n", "\n").split("\n");
        boolean inCode = false;
        List<String> codeLines = new ArrayList<>();
        List<List<String>> tableRows = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("```")) {
                flushTable(doc, tableRows);
                if (inCode) {
                    doc.paragraph(String.join(" ", codeLines), false, 18, "333333", null);
                    codeLines.clear();
                    inCode = false;
                } else {
                    inCode = true;
                }
                continue;
            }
            if (inCode) {
                codeLines.add(raw);
                continue;
            }
            if (isTableLine(line)) {
                if (!isTableSeparator(line)) tableRows.add(parseRow(line));
                continue;
            }
            flushTable(doc, tableRows);
            if (line.isEmpty() || line.equals("---") || line.equals("***")) continue;
            if (line.startsWith("#")) {
                int level = 0;
                while (level < line.length() && line.charAt(level) == '#') level++;
                String text = clean(line.substring(Math.min(level, 6)).trim());
                if (!text.isEmpty()) doc.heading(text, Math.min(3, Math.max(1, level - 1)));
                continue;
            }
            if (line.startsWith("> ")) {
                doc.paragraph(clean(line.substring(2)), false, 18, "595959", null);
                continue;
            }
            if (line.matches("^[-*+]\\s+.*") || line.matches("^\\d+[.)]\\s+.*")) {
                String text = clean(line.replaceFirst("^([-*+]|\\d+[.)])\\s+", ""));
                doc.paragraph("• " + text, false, 20, null, null);
                continue;
            }
            doc.paragraph(clean(line), false, 20, null, null);
        }
        flushTable(doc, tableRows);
        if (inCode && !codeLines.isEmpty()) {
            doc.paragraph(String.join(" ", codeLines), false, 18, "333333", null);
        }
        return doc;
    }

    /** 连续相邻表格行合并为一张表 */
    private static void flushTable(OrderBookDoc doc, List<List<String>> rows) {
        if (rows.isEmpty()) return;
        List<String> headers = rows.get(0);
        doc.table(headers, rows.subList(1, rows.size()));
        rows.clear();
    }

    private static boolean isTableLine(String line) {
        return line.startsWith("|") && line.contains("|");
    }

    private static boolean isTableSeparator(String line) {
        return line.startsWith("|") && line.matches("^[|\\s:\\-]+$") && line.contains("-");
    }

    private static List<String> parseRow(String line) {
        String inner = line.replaceFirst("^\\|", "").replaceFirst("\\|$", "");
        String[] parts = inner.split("\\|", -1);
        List<String> out = new ArrayList<>();
        for (String p : parts) out.add(clean(p));
        return out;
    }

    /** 去除常见 Markdown 行内格式符号，保留纯文本 */
    private static String clean(String s) {
        return s == null ? "" : s.replace("**", "").replace("__", "")
                .replace("`", "").replace("\\|", "|").trim();
    }
}

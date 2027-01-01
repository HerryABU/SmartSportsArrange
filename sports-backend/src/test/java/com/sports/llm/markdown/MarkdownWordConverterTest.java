package com.sports.llm.markdown;

import com.sports.service.export.WordOrderBookService;
import com.sports.service.export.orderbook.document.DocBlock;
import com.sports.service.export.orderbook.document.OrderBookDoc;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 验证 Markdown→秩序册文档模型→OOXML .docx 的完整链路。 */
class MarkdownWordConverterTest {

    private final MarkdownWordConverter converter = new MarkdownWordConverter(mock(WordOrderBookService.class));

    @Test
    void parsesHeadingsTablesListsAndBold() {
        String md = """
                # 编排建议
                **结论**：容量充足。
                ## 容量表
                | 项目 | 人数 |
                | --- | --- |
                | 100米 | 24 |
                | 跳远 | 16 |
                - 增加 1 个径赛场地
                1. 调整天数
                """;
        OrderBookDoc doc = converter.toDoc(md, "测试标题");
        assertTrue(doc.blocks().stream().anyMatch(b -> b instanceof DocBlock.Heading h
                && h.text().equals("编排建议") && h.level() == 1));
        assertTrue(doc.blocks().stream().anyMatch(b -> b instanceof DocBlock.Paragraph p
                && p.text().contains("结论：容量充足")));
        DocBlock.Table table = doc.blocks().stream()
                .filter(b -> b instanceof DocBlock.Table)
                .map(b -> (DocBlock.Table) b)
                .findFirst().orElseThrow();
        assertEquals(2, table.headers().size());
        assertEquals(2, table.rows().size());
        assertEquals("100米", table.rows().get(0).get(0));
        assertEquals(1, doc.blocks().stream().filter(b -> b instanceof DocBlock.Table).count(),
                "连续表格行应合并成一张表");
    }

    @Test
    void producesValidDocxZipWithRealOoxmlPackaging() throws Exception {
        WordOrderBookService word = new WordOrderBookService(
                mock(com.sports.repository.arrange.ArrangementRepository.class),
                mock(com.sports.repository.event.EventRepository.class),
                mock(com.sports.repository.registration.RegistrationRepository.class),
                mock(com.sports.service.export.orderbook.OrderBookDocumentBuilder.class),
                new com.sports.service.export.orderbook.OrderBookWordRenderer());
        byte[] data = new MarkdownWordConverter(word).toDocx("# 标题\n| A | B |\n|---|---|\n| 1 | 2 |", "标题");
        assertTrue(data.length > 100);
        boolean foundDocument = false;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if ("word/document.xml".equals(e.getName())) {
                    foundDocument = true;
                    String xml = new String(zis.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    assertTrue(xml.contains("标题"));
                    assertTrue(xml.contains("<w:tbl>"));
                }
            }
        }
        assertTrue(foundDocument, "应包含 word/document.xml");
    }
}

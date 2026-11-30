package com.zhikeban.bishe.service;

import com.zhikeban.bishe.web.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * `DocumentTextExtractor` 单测——**真的生成** PDF/DOCX/PPTX 字节流再抽回来，
 * 不是打桩。覆盖：正常抽取、纯文本、不支持的类型、空文件、抽取不到文本。
 */
class DocumentTextExtractorTest {

    private final DocumentTextExtractor extractor = new DocumentTextExtractor();

    private static byte[] pdf(String line) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(line);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx(String line) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(line);
            doc.createTable(1, 2).getRow(0).getCell(0).setText("表格内容");
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pptx(String line) throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = ppt.createSlide();
            XSLFTextBox box = slide.createTextBox();
            box.setText(line);
            ppt.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void extractsTextFromPdf() throws Exception {
        String text = extractor.extract("讲义.pdf", pdf("Cosine similarity is a measure."));

        assertThat(text).contains("Cosine similarity");
    }

    @Test
    void extractsParagraphsAndTablesFromDocx() throws Exception {
        String text = extractor.extract("讲义.docx", docx("数据库命名规则"));

        assertThat(text).contains("数据库命名规则").contains("表格内容");
    }

    @Test
    void extractsTextFromPptx() throws Exception {
        String text = extractor.extract("课件.pptx", pptx("第1章 绪论"));

        assertThat(text).contains("第1章 绪论");
    }

    @Test
    void readsPlainTextAndStripsBom() {
        byte[] bytes = ("\uFEFF第一行\r\n第二行\r\n\r\n\r\n第三行").getBytes(StandardCharsets.UTF_8);

        String text = extractor.extract("notes.md", bytes);

        assertThat(text).doesNotContain("\uFEFF").contains("第一行").contains("第三行");
        assertThat(text).doesNotContain("\r");
    }

    @Test
    void unsupportedExtensionIs415() {
        assertThatThrownBy(() -> extractor.extract("a.doc", "x".getBytes()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(415));
    }

    @Test
    void emptyFileIs400() {
        assertThatThrownBy(() -> extractor.extract("a.pdf", new byte[0]))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void blankContentIsReportedAsNoText() {
        assertThatThrownBy(() -> extractor.extract("blank.txt", "   \n\n  ".getBytes()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400))
                .hasMessageContaining("未从文件中抽到文本");
    }

    @Test
    void corruptPdfBecomesA400NotA500() {
        assertThatThrownBy(() -> extractor.extract("broken.pdf", "not a pdf".getBytes()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void extensionIsCaseInsensitiveAndFilenameMayBeNull() {
        assertThat(DocumentTextExtractor.extensionOf("A.PDF")).isEqualTo("pdf");
        assertThat(DocumentTextExtractor.extensionOf("noext")).isEmpty();
        assertThat(DocumentTextExtractor.extensionOf(null)).isEmpty();
    }
}

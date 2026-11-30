package com.zhikeban.bishe.service;

import com.zhikeban.bishe.web.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 文档文本抽取：PDF / DOCX / PPTX / 纯文本 → 纯字符串，供 {@link IngestService} 切片入库。
 *
 * <p>★ 这是本轮补上的"二进制 → 文本"入口。此前入库接口只收纯文本，PDF/PPT 得用户自己
 * 复制粘贴；现在可以直接上传文件。
 *
 * <p>★ 支持的格式是**白名单**，不是"什么都能解"：
 * <ul>
 *   <li>{@code .pdf} —— PDFBox 抽文本层（扫描件没有文本层，抽不出来，会如实报错）；</li>
 *   <li>{@code .docx} / {@code .pptx} —— POI 抽段落与表格；</li>
 *   <li>{@code .txt} / {@code .md} / {@code .csv} —— 按 UTF-8 读。</li>
 * </ul>
 * 旧版二进制 {@code .doc} / {@code .ppt} 不在白名单（需要 HWPF/HSLF，且格式老旧，不做）。
 */
@Service
public class DocumentTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(DocumentTextExtractor.class);

    /** 单文件上限（与 {@code spring.servlet.multipart.max-file-size} 对齐）。 */
    public static final long MAX_BYTES = 20L * 1024 * 1024;

    /**
     * 抽取文本。
     *
     * @param filename 原始文件名（用来判类型）
     * @param bytes    文件内容
     * @return 非空文本（已 strip）
     */
    public String extract(String filename, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw ApiException.badRequest("文件为空");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ApiException(413, "文件过大：" + bytes.length + " 字节，上限 " + MAX_BYTES);
        }
        String ext = extensionOf(filename);
        try {
            String text = switch (ext) {
                case "pdf" -> fromPdf(bytes);
                case "docx" -> fromDocx(bytes);
                case "pptx" -> fromPptx(bytes);
                case "txt", "md", "markdown", "csv" -> new String(bytes, StandardCharsets.UTF_8);
                default -> throw new ApiException(415, "不支持的文件类型：." + ext
                        + "（支持 pdf / docx / pptx / txt / md / csv）");
            };
            String cleaned = cleanup(text);
            if (cleaned.isBlank()) {
                throw ApiException.badRequest("未从文件中抽到文本（扫描版 PDF 需要先做 OCR）：" + filename);
            }
            log.info("文档解析完成：{}（{} 类型，{} 字符）", filename, ext, cleaned.length());
            return cleaned;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("文件解析失败（" + ext + "）：" + e.getMessage());
        }
    }

    private String fromPdf(byte[] bytes) throws Exception {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(doc);
        }
    }

    private String fromDocx(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (XWPFParagraph p : doc.getParagraphs()) {
                if (!p.getText().isBlank()) {
                    sb.append(p.getText()).append('\n');
                }
            }
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        sb.append(cell.getText()).append('\t');
                    }
                    sb.append('\n');
                }
            }
        }
        return sb.toString();
    }

    private String fromPptx(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            for (XSLFSlide slide : ppt.getSlides()) {
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape) {
                        String t = textShape.getText();
                        if (t != null && !t.isBlank()) {
                            sb.append(t).append('\n');
                        }
                    }
                }
            }
        }
        return sb.toString();
    }

    /** 去 BOM、统一换行、压掉多余空行。 */
    static String cleanup(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace("\uFEFF", "")
                .replace("\r\n", "\n")
                .replace('\r', '\n');
        t = t.replaceAll("[ \\t]+\\n", "\n").replaceAll("\n{3,}", "\n\n");
        return t.strip();
    }

    static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}

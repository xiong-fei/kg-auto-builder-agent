package com.kgbuilder.document;

import com.kgbuilder.common.BizException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 通用多格式文档解析器：支持 MD / TXT / PDF (PDFBox 3) / DOCX (POI)，保留页码锚点。
 */
@Component
public class DocumentParser {

    public ParsedDocument parse(String filename, byte[] bytes) {
        String safeName = filename == null ? "untitled.txt" : filename.trim();
        String fileType = detectFileType(safeName);
        List<PageContent> pages = switch (fileType) {
            case "PDF" -> parsePdf(bytes);
            case "DOCX" -> parseDocx(bytes);
            case "MD", "TXT" -> parsePlainText(bytes);
            default -> throw BizException.badRequest("不支持的文件格式：" + safeName + "，当前支持 MD、TXT、PDF、DOCX");
        };

        StringBuilder full = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            if (i > 0) {
                full.append("\n");
            }
            full.append(pages.get(i).text());
        }
        String rawText = full.toString();
        return new ParsedDocument(safeName, fileType, rawText, pages);
    }

    public String detectFileType(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
            return "MD";
        }
        if (lower.endsWith(".txt")) {
            return "TXT";
        }
        if (lower.endsWith(".pdf")) {
            return "PDF";
        }
        if (lower.endsWith(".docx")) {
            return "DOCX";
        }
        return "UNKNOWN";
    }

    private List<PageContent> parsePlainText(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\r", "\n");
        return List.of(new PageContent(1, text));
    }

    private List<PageContent> parsePdf(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            int totalPages = doc.getNumberOfPages();
            List<PageContent> pages = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper();
            for (int p = 1; p <= totalPages; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = stripper.getText(doc).replace("\r\n", "\n").replace("\r", "\n");
                pages.add(new PageContent(p, text));
            }
            return pages.isEmpty() ? List.of(new PageContent(1, "")) : pages;
        } catch (Exception ex) {
            throw BizException.badRequest("PDF 解析失败：" + ex.getMessage());
        }
    }

    private List<PageContent> parseDocx(byte[] bytes) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
                String line = p.getText();
                if (line != null && !line.isBlank()) {
                    sb.append(line.trim()).append("\n");
                }
            }
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    List<String> cells = new ArrayList<>();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        cells.add(cell.getText() == null ? "" : cell.getText().replace("\n", " ").trim());
                    }
                    sb.append("| ").append(String.join(" | ", cells)).append(" |\n");
                }
            }
            return List.of(new PageContent(1, sb.toString()));
        } catch (Exception ex) {
            throw BizException.badRequest("DOCX 解析失败：" + ex.getMessage());
        }
    }

    public record PageContent(int pageNo, String text) {}

    public record ParsedDocument(String filename, String fileType, String rawText, List<PageContent> pages) {}
}

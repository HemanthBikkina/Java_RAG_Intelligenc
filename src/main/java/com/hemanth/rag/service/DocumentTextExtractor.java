package com.hemanth.rag.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Extracts structured text and metadata from supported document formats:
 * PDF (page-aware via PDFBox 3.0), DOCX (table and heading aware via Apache POI),
 * TXT, Markdown, CSV, and JSON.
 */
@Component
public class DocumentTextExtractor {

    /**
     * Backward-compatible method returning full extracted text.
     */
    public String extract(MultipartFile file) throws Exception {
        return extractDocument(file).getCombinedText();
    }

    /**
     * Performs structured extraction from a web MultipartFile.
     */
    public ExtractedDocument extractDocument(MultipartFile file) throws Exception {
        if (file == null) {
            throw new IllegalArgumentException("File cannot be null.");
        }
        return extractDocument(file.getOriginalFilename(), file.getBytes());
    }

    /**
     * Performs structured extraction directly from filename and bytes.
     * Allows non-web, CLI, or test usage without requiring web context.
     */
    public ExtractedDocument extractDocument(String filename, byte[] bytes) throws Exception {
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("A file name is required.");
        }

        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("The uploaded file is empty.");
        }

        String sha256 = calculateSha256(bytes);
        String lower = filename.toLowerCase(Locale.ROOT);
        String fileType = detectFileType(lower);

        List<DocumentSection> sections;
        int pageCount = 1;

        if (lower.endsWith(".pdf")) {
            PdfExtractionResult pdfResult = extractPdf(bytes);
            sections = pdfResult.sections();
            pageCount = pdfResult.pageCount();
        } else if (lower.endsWith(".docx")) {
            sections = extractDocx(new ByteArrayInputStream(bytes));
        } else if (lower.endsWith(".csv") || lower.endsWith(".tsv")) {
            sections = extractCsv(new String(bytes, StandardCharsets.UTF_8), lower.endsWith(".tsv") ? "\t" : ",");
        } else if (lower.endsWith(".json")) {
            sections = extractJson(new String(bytes, StandardCharsets.UTF_8));
        } else if (lower.endsWith(".txt") || lower.endsWith(".md")) {
            sections = extractTextOrMarkdown(new String(bytes, StandardCharsets.UTF_8), filename);
        } else {
            throw new IllegalArgumentException("Unsupported file type: " + filename +
                    ". Supported types: PDF, DOCX, TXT, MD, CSV, JSON.");
        }

        int totalChars = sections.stream()
                .mapToInt(s -> s.content() != null ? s.content().length() : 0)
                .sum();

        if (totalChars == 0) {
            throw new IllegalArgumentException("No readable text was extracted from " + filename +
                    ". For scanned PDFs, please use an OCR tool before indexing.");
        }

        return new ExtractedDocument(
                filename,
                fileType,
                bytes.length,
                totalChars,
                pageCount,
                sha256,
                sections
        );
    }

    private PdfExtractionResult extractPdf(byte[] bytes) throws Exception {
        List<DocumentSection> sections = new ArrayList<>();
        int pageCount;

        try (PDDocument document = Loader.loadPDF(bytes)) {
            pageCount = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();

            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document);

                if (pageText != null && !pageText.isBlank()) {
                    String cleanText = cleanWhitespace(pageText);
                    String title = detectSectionTitle(cleanText, "Page " + page);
                    sections.add(new DocumentSection(title, page, cleanText));
                }
            }
        }

        if (sections.isEmpty() && pageCount > 0) {
            throw new IllegalArgumentException(
                    "The PDF contains " + pageCount + " pages but no text could be extracted. " +
                            "This PDF appears to be a scanned image or requires OCR.");
        }

        return new PdfExtractionResult(sections, pageCount);
    }

    private record PdfExtractionResult(List<DocumentSection> sections, int pageCount) {}

    private List<DocumentSection> extractDocx(InputStream inputStream) throws Exception {
        List<DocumentSection> sections = new ArrayList<>();
        try (XWPFDocument document = new XWPFDocument(inputStream)) {
            String currentTitle = "General";
            StringBuilder sectionContent = new StringBuilder();

            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph para) {
                    String text = para.getText();
                    if (text == null || text.isBlank()) {
                        continue;
                    }
                    String style = para.getStyle();
                    boolean isHeading = style != null && style.toLowerCase(Locale.ROOT).startsWith("heading");

                    if (isHeading || isHeaderCandidate(text)) {
                        if (!sectionContent.isEmpty()) {
                            sections.add(new DocumentSection(currentTitle, null, cleanWhitespace(sectionContent.toString())));
                            sectionContent.setLength(0);
                        }
                        currentTitle = text.trim();
                    } else {
                        sectionContent.append(text).append("\n");
                    }
                } else if (element instanceof XWPFTable table) {
                    String tableMarkdown = formatTableAsMarkdown(table);
                    if (!tableMarkdown.isBlank()) {
                        sectionContent.append("\n").append(tableMarkdown).append("\n");
                    }
                }
            }

            if (!sectionContent.isEmpty()) {
                sections.add(new DocumentSection(currentTitle, null, cleanWhitespace(sectionContent.toString())));
            }
        }

        if (sections.isEmpty()) {
            sections.add(new DocumentSection("Document", null, ""));
        }

        return sections;
    }

    private String formatTableAsMarkdown(XWPFTable table) {
        StringBuilder sb = new StringBuilder();
        List<XWPFTableRow> rows = table.getRows();
        if (rows == null || rows.isEmpty()) {
            return "";
        }

        boolean isHeader = true;
        for (XWPFTableRow row : rows) {
            sb.append("|");
            for (XWPFTableCell cell : row.getTableCells()) {
                String cellText = cell.getText().replace("|", "\\|").replace("\n", " ").trim();
                sb.append(" ").append(cellText).append(" |");
            }
            sb.append("\n");

            if (isHeader) {
                sb.append("|");
                for (int i = 0; i < row.getTableCells().size(); i++) {
                    sb.append(" --- |");
                }
                sb.append("\n");
                isHeader = false;
            }
        }
        return sb.toString();
    }

    private List<DocumentSection> extractTextOrMarkdown(String text, String filename) {
        List<DocumentSection> sections = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return sections;
        }

        String[] lines = text.split("\r?\n");
        String currentTitle = "Introduction";
        StringBuilder currentContent = new StringBuilder();

        for (String line : lines) {
            String trimmed = line.trim();

            if (trimmed.startsWith("#") || isHeaderCandidate(trimmed)) {
                if (!currentContent.isEmpty()) {
                    String body = cleanWhitespace(currentContent.toString());
                    if (!body.isBlank()) {
                        sections.add(new DocumentSection(currentTitle, null, body));
                    }
                    currentContent.setLength(0);
                }
                currentTitle = trimmed.replaceAll("^#+\\s*", "");
            } else {
                currentContent.append(line).append("\n");
            }
        }

        if (!currentContent.isEmpty()) {
            String body = cleanWhitespace(currentContent.toString());
            if (!body.isBlank()) {
                sections.add(new DocumentSection(currentTitle, null, body));
            }
        }

        if (sections.isEmpty()) {
            sections.add(new DocumentSection(filename, null, cleanWhitespace(text)));
        }

        return sections;
    }

    private List<DocumentSection> extractCsv(String csvContent, String delimiter) {
        List<DocumentSection> sections = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(csvContent))) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.isBlank()) {
                return sections;
            }

            String[] headers = headerLine.split(delimiter);
            for (int i = 0; i < headers.length; i++) {
                headers[i] = headers[i].trim().replaceAll("^\"|\"$", "");
            }

            StringBuilder rowBatch = new StringBuilder();
            String line;
            int rowNumber = 0;
            int batchNumber = 1;

            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                rowNumber++;
                String[] values = line.split(delimiter);
                rowBatch.append("Row ").append(rowNumber).append(": ");

                for (int i = 0; i < headers.length; i++) {
                    String header = headers[i];
                    String value = i < values.length ? values[i].trim().replaceAll("^\"|\"$", "") : "";
                    rowBatch.append(header).append("=").append(value);
                    if (i < headers.length - 1) {
                        rowBatch.append(", ");
                    }
                }
                rowBatch.append("\n");

                if (rowNumber % 25 == 0) {
                    sections.add(new DocumentSection("Records " + (rowNumber - 24) + " - " + rowNumber,
                            null, rowBatch.toString().trim()));
                    rowBatch.setLength(0);
                    batchNumber++;
                }
            }

            if (!rowBatch.isEmpty()) {
                sections.add(new DocumentSection("Records batch " + batchNumber,
                        null, rowBatch.toString().trim()));
            }
        } catch (Exception ignored) {}

        return sections;
    }

    private List<DocumentSection> extractJson(String jsonContent) {
        List<DocumentSection> sections = new ArrayList<>();
        String cleaned = cleanWhitespace(jsonContent);
        if (!cleaned.isBlank()) {
            sections.add(new DocumentSection("JSON Payload", null, cleaned));
        }
        return sections;
    }

    private boolean isHeaderCandidate(String text) {
        if (text == null || text.isBlank() || text.length() > 80) {
            return false;
        }
        return text.matches("^[0-9]+[.)]\\s+[A-Z0-9].*") ||
                (text.length() > 3 && text.equals(text.toUpperCase(Locale.ROOT)) && text.matches(".*[A-Z].*"));
    }

    private String detectSectionTitle(String text, String fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        String[] lines = text.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isBlank() && trimmed.length() <= 80) {
                return trimmed.replaceAll("^#+\\s*", "");
            }
        }
        return fallback;
    }

    private String cleanWhitespace(String text) {
        if (text == null) return "";
        return text.replace("\r\n", "\n")
                .replaceAll("[\\t ]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private String calculateSha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            return Long.toHexString(System.currentTimeMillis());
        }
    }

    private String detectFileType(String lower) {
        if (lower.endsWith(".pdf")) return "PDF";
        if (lower.endsWith(".docx")) return "DOCX";
        if (lower.endsWith(".txt")) return "TXT";
        if (lower.endsWith(".md")) return "MD";
        if (lower.endsWith(".csv")) return "CSV";
        if (lower.endsWith(".tsv")) return "TSV";
        if (lower.endsWith(".json")) return "JSON";
        return "UNKNOWN";
    }
}

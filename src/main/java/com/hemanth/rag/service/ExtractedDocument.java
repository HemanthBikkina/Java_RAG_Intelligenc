package com.hemanth.rag.service;

import java.util.List;

/**
 * Structured document output produced by DocumentTextExtractor.
 */
public record ExtractedDocument(
        String fileName,
        String fileType,
        long fileSizeBytes,
        int totalCharacters,
        int pageCount,
        String sha256Hash,
        List<DocumentSection> sections
) {
    /**
     * Helper to get full combined text for backward compatibility or simple processing.
     */
    public String getCombinedText() {
        if (sections == null || sections.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (DocumentSection section : sections) {
            if (section.content() != null && !section.content().isBlank()) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append(section.content());
            }
        }
        return sb.toString();
    }
}


package com.hemanth.rag.service;

/**
 * A logical section or page extracted from a document.
 */
public record DocumentSection(
        String title,
        Integer pageNumber,
        String content
) {}


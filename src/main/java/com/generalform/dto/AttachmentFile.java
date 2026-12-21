package com.generalform.dto;

/**
 * In-memory copy of an uploaded employee document.
 * Uploaded multipart parts are cleaned up when the HTTP request completes,
 * so files must be copied before being handed to a background email job.
 */
public record AttachmentFile(String filename, String contentType, byte[] content) {
}

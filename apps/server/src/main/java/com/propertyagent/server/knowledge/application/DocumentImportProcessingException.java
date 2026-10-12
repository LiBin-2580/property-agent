package com.propertyagent.server.knowledge.application;

/** 固定问题码与安全提示；不保留解析异常信息，避免日志或响应含文档内容。 */
public final class DocumentImportProcessingException extends RuntimeException {

    private final String code;
    private final int status;

    public DocumentImportProcessingException(String code, int status, String detail, Throwable cause) {
        super(detail, cause);
        this.code = code;
        this.status = status;
    }

    public String code() { return code; }
    public int status() { return status; }
    public String safeDetail() { return getMessage(); }
}

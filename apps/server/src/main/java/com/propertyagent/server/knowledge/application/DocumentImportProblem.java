package com.propertyagent.server.knowledge.application;

import org.springframework.http.HttpStatus;

/** 可安全持久化并按相同状态码重放的导入失败快照。 */
public record DocumentImportProblem(String code, HttpStatus status, String detail) {
}

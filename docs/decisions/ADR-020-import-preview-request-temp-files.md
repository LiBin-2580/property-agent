---
title: 导入映射预检的请求期临时文件边界
status: Active
version: 1.0.1
owner: 项目负责人
reviewers:
  - 项目负责人
last_updated: 2026-10-04
last_reviewed: 2026-10-04
source_of_truth_for:
  - 导入映射预检 multipart 请求内容的临时缓冲与清理边界
related_documents:
  - docs/02-v1-prd.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/plans/completed/P016-B03-10c-import-mapping-preview.md
---

# ADR-020：导入映射预检的请求期临时文件边界

## 状态

Active。项目负责人于 2026-10-04 批准允许 multipart 容器在预检请求期间使用容器管理的临时目录缓冲；该决定不授权编码。

## 背景

`POST /api/v1/imports/mapping-preview` 需要解析不超过 10 MiB 的 `.xlsx`。Active System Design 原先要求请求内存处理，但 Spring Boot 默认 multipart threshold 为 0，会由容器将请求文件缓冲到临时目录。将全局 threshold 提高到 10 MiB 会改变既有最多 9 张图片、单次请求最大 91 MiB 的上传内存行为。

## 决定

1. 映射预检允许 Servlet multipart 容器在受保护、非持久化的容器临时目录缓冲当前请求文件。
2. 临时文件只为当前 HTTP 请求服务；响应结束时，无论成功或失败，都必须清理。容器临时目录不得配置为持久卷，容器替换后不得保留该数据。
3. 预检不得把文件复制到对象存储、数据库或其他持久位置；不得创建 ImportBatch、WorkflowTask、ImportError、台账变更或 AuditEvent。
4. 不提高全局 multipart `file-size-threshold`，不改变已有报修图片的请求大小和内存预算。
5. 文件名、原始表头、单元格、姓名、手机号和请求体不得写入日志；测试必须覆盖成功与失败响应结束后临时目录无残留。

## 考虑过的方案

- 将全局 threshold 提高到 10 MiB：拒绝，会改变既有多文件请求的内存占用。
- 坚持预检严格只在 JVM heap 内存处理：本次不选；当前框架默认 multipart 行为会使用临时目录，改成 endpoint 专属内存处理需要另行验证实现和并发容量。

## 后果与验证

- 更新 PRD、System Design、OpenAPI、Quality、10.c Child Spec 和实施计划。
- TEST-IMP-003 验证请求期缓冲无持久副作用，成功与失败响应结束后临时文件均清理；实现不得触碰常规多图片请求的全局阈值。
- 本 ADR 只确认请求期临时缓冲边界，不等同于 B03 Phase 2/3 放行或编码授权。

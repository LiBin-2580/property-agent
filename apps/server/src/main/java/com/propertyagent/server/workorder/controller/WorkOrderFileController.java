package com.propertyagent.server.workorder.controller;

import com.propertyagent.server.workorder.application.WorkOrderApplicationService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 文件对象级授权下载；授权判断留在 workorder application service。 */
@RestController
@RequestMapping("/api/v1/files")
public class WorkOrderFileController {
    private final WorkOrderApplicationService service;
    public WorkOrderFileController(WorkOrderApplicationService service) { this.service = service; }

    @GetMapping("/{fileId}")
    public ResponseEntity<Resource> downloadFile(@PathVariable UUID fileId) {
        WorkOrderApplicationService.DownloadedFile file = service.downloadFile(fileId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.mimeType()))
                .header("Content-Disposition", ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(new InputStreamResource(file.stream()));
    }
}

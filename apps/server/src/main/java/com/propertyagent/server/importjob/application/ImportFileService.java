package com.propertyagent.server.importjob.application;

import com.propertyagent.server.importjob.domain.ImportError;
import com.propertyagent.server.shared.BusinessException;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;

/**
 * 导入文件服务（System Design §11.1，P003-M2-3 假设 6/9）。
 *
 * <p>职责：上传硬校验（.xlsx 扩展名 + PK 文件头 + ≤10 MiB，MIME 软校验）、
 * MinIO 私有 bucket 存取（Key 服务端生成 {@code tenant/{tenantId}/imports/{uuid}.xlsx}，
 * 原文件名仅元数据）、模板生成（POI）、错误报告生成（SXSSF 流式，万行级内存受控）。</p>
 */
@Service
public class ImportFileService {

    /** 上传硬限制：10 MiB（与前端/Nginx 同一限制，System Design §11.1）。 */
    public static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    /** ZIP 魔数（xlsx 文件头）。 */
    private static final byte[] PK_HEADER = {(byte) 0x50, (byte) 0x4B, 0x03, 0x04};

    /** 模板版本（V1 单版本；后续加列升 v2 由校验引擎按版本路由）。 */
    public static final String TEMPLATE_VERSION = "v1";

    /** 模板列头（P003-M2-3 假设 1，* = 必填）。 */
    public static final String[] TEMPLATE_HEADERS = {
            "楼栋名称*", "楼栋编码", "房屋编号*", "面积*", "备注", "联系人姓名*", "手机号*", "主要缴费责任人(Y/N)"
    };

    private static final Logger log = LoggerFactory.getLogger(ImportFileService.class);

    private final MinioClient minioClient;
    private final com.propertyagent.server.config.ObjectStorageProperties storageProps;

    public ImportFileService(MinioClient minioClient,
                             com.propertyagent.server.config.ObjectStorageProperties storageProps) {
        this.minioClient = minioClient;
        this.storageProps = storageProps;
    }

    // ---------- 上传校验（假设 6） ----------

    /**
     * 上传硬校验：扩展名 + PK 文件头 + ≤10 MiB → 不满足 400 INVALID_FILE；
     * MIME 软校验（客户端 MIME 可能不准，仅记录不拒绝）。
     */
    public void validateUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalidFile("未收到文件");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        // 错误详情与日志均不回显文件名（NFR-SEC-002 脱敏；预检与正式上传共用此校验）
        if (!name.toLowerCase().endsWith(".xlsx")) {
            throw invalidFile("仅支持 .xlsx 文件");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw invalidFile("文件超过 10 MiB 上限");
        }
        byte[] head = new byte[4];
        try (InputStream in = file.getInputStream()) {
            int read = in.read(head);
            if (read < 4 || !matchesPkHeader(head)) {
                throw invalidFile("文件内容不是有效的 Excel（.xlsx）文件");
            }
        } catch (IOException ex) {
            throw invalidFile("读取文件失败");
        }
        String mime = file.getContentType();
        if (mime != null && !mime.isBlank()
                && !mime.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) {
            // 软校验仅记录 MIME，不记录文件名（NFR-SEC-002）
            log.warn("上传 MIME 异常（软校验，仅记录）：mime={}", mime);
        }
    }

    private static boolean matchesPkHeader(byte[] head) {
        for (int i = 0; i < 4; i++) {
            if (head[i] != PK_HEADER[i]) {
                return false;
            }
        }
        return true;
    }

    private static BusinessException invalidFile(String detail) {
        return new BusinessException("INVALID_FILE", HttpStatus.BAD_REQUEST, detail);
    }

    // ---------- MinIO 存取（假设 6：私有 bucket、服务端 Key） ----------

    /** 存入原文件，返回服务端生成的 Key。 */
    public String storeOriginal(UUID tenantId, String originalFileName, InputStream in) throws IOException {
        String key = "tenant/" + tenantId + "/imports/" + UUID.randomUUID() + ".xlsx";
        ensureBucket();
        try {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(storageProps.getBucket())
                    .object(key)
                    .stream(in, -1, 5 * 1024 * 1024)
                    .contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                    .build());
        } catch (Exception ex) {
            throw new IOException("对象存储写入失败", ex);
        }
        log.info("原文件已存对象存储 key={} fileName={} tenantId={}", key, originalFileName, tenantId);
        return key;
    }

    /** 读取原文件（校验任务用）。 */
    public InputStream loadOriginal(String objectKey) throws IOException {
        ensureBucket();
        try {
            return minioClient.getObject(GetObjectArgs.builder()
                    .bucket(storageProps.getBucket())
                    .object(objectKey)
                    .build());
        } catch (Exception ex) {
            throw new IOException("对象存储读取失败：" + objectKey, ex);
        }
    }

    private void ensureBucket() throws IOException {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder()
                    .bucket(storageProps.getBucket()).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder()
                        .bucket(storageProps.getBucket()).build());
            }
        } catch (Exception ex) {
            throw new IOException("对象存储 bucket 不可用：" + storageProps.getBucket(), ex);
        }
    }

    // ---------- 模板生成（假设 1：单 Sheet + 版本单元格） ----------

    /** 生成导入模板（200 xlsx；I1 单元格携带模板版本，解析时校验版本路由）。 */
    public byte[] generateTemplate() throws IOException {
        try (Workbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("台账导入");
            CellStyle headerStyle = wb.createCellStyle();
            headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);

            Row header = sheet.createRow(0);
            for (int i = 0; i < TEMPLATE_HEADERS.length; i++) {
                org.apache.poi.ss.usermodel.Cell cell = header.createCell(i);
                cell.setCellValue(TEMPLATE_HEADERS[i]);
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(i, 18 * 256);
            }
            // 模板版本单元格（表头区外，解析时读取）
            header.createCell(TEMPLATE_HEADERS.length).setCellValue(TEMPLATE_VERSION);

            // 房屋编号唯一性说明（批注不参与解析）：小区内唯一，跨楼栋也不能重复
            //（P003-M2-3 发现 12：真实用户按楼栋习惯重复编号导致整批 DUPLICATE_UNIT）
            org.apache.poi.ss.usermodel.Drawing<?> drawing = sheet.createDrawingPatriarch();
            org.apache.poi.ss.usermodel.Comment note = drawing.createCellComment(
                    new org.apache.poi.xssf.usermodel.XSSFClientAnchor(0, 0, 0, 0, 2, 0, 4, 3));
            note.setString(new org.apache.poi.xssf.usermodel.XSSFRichTextString(
                    "房屋编号在小区内必须唯一（不同楼栋也不能重复），建议形如 1-101、2-101"));
            note.setAuthor("物业 Agent");
            header.getCell(2).setCellComment(note);

            wb.write(out);
            return out.toByteArray();
        }
    }

    // ---------- 错误报告生成（假设 9：SXSSF 流式，行号/字段/错误码/消息/建议） ----------

    public byte[] generateErrorReport(List<ImportError> errors) throws IOException {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(100);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("错误报告");
            String[] headers = {"行号", "字段", "错误码", "消息", "修复建议"};
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            int rowIdx = 1;
            for (ImportError error : errors) {
                Row row = sheet.createRow(rowIdx++);
                row.createCell(0).setCellValue(error.getRowNo());
                row.createCell(1).setCellValue(error.getField());
                row.createCell(2).setCellValue(error.getErrorCode());
                row.createCell(3).setCellValue(error.getMessage());
                row.createCell(4).setCellValue(error.getSuggestion());
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
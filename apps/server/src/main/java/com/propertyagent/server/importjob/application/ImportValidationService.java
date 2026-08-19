package com.propertyagent.server.importjob.application;

import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.domain.ImportError;
import com.propertyagent.server.importjob.repository.ImportJobRepository;
import com.propertyagent.server.identity.api.OwnerAccountWriteService;
import com.propertyagent.server.property.api.PropertyLedgerQueryService;
import com.propertyagent.server.property.api.PropertyLedgerBriefs;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 导入校验引擎（P003-M2-3 假设 1/2/6，FR-ADM-007/009）。
 *
 * <p>XSSF SAX 流式解析（XSSFSheetXMLHandler 事件模型，10 MiB 上限内存受控），
 * 逐行字段级校验（必填/手机号/面积/责任人列/楼栋归属/重复房屋/重复账号/现有冲突）；
 * 校验阶段不修改台账（FR-ADM-008），只写 import_error 并计算 summary，
 * 完成后批次置 INVALID（有错误）或 READY（全通过）。</p>
 *
 * <p>错误码：REQUIRED_FIELD / INVALID_PHONE / INVALID_AREA / INVALID_FORMAT /
 * NO_BUILDING / DUPLICATE_UNIT / DUPLICATE_ACCOUNT / DUPLICATE_BUILDING_CODE /
 * TEMPLATE_VERSION_UNSUPPORTED（契约码表示例外扩展，spec 假设 1 已确认）。</p>
 */
@Service
public class ImportValidationService {

    private static final Logger log = LoggerFactory.getLogger(ImportValidationService.class);

    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final BigDecimal AREA_MAX = new BigDecimal("99999999.99");

    /** 模板列索引（与 ImportFileService.TEMPLATE_HEADERS 对应）。 */
    private static final int COL_BUILDING_NAME = 0;
    private static final int COL_BUILDING_CODE = 1;
    private static final int COL_UNIT_NO = 2;
    private static final int COL_AREA = 3;
    private static final int COL_REMARK = 4;
    private static final int COL_CONTACT_NAME = 5;
    private static final int COL_PHONE = 6;
    private static final int COL_PRIMARY_PAYER = 7;
    private static final int COL_TEMPLATE_VERSION = 8;

    private final ImportJobRepository importJobRepository;
    private final PropertyLedgerQueryService ledgerQueryService;
    private final OwnerAccountWriteService ownerAccountWriteService;

    public ImportValidationService(ImportJobRepository importJobRepository,
                                   PropertyLedgerQueryService ledgerQueryService,
                                   OwnerAccountWriteService ownerAccountWriteService) {
        this.importJobRepository = importJobRepository;
        this.ledgerQueryService = ledgerQueryService;
        this.ownerAccountWriteService = ownerAccountWriteService;
    }

    /**
     * 校验批次（Worker 在重建的租户上下文内调用，P003-M2-3 发现 4）。
     * 返回是否全部通过（true=READY，false=INVALID）。
     *
     * <p>事务：Worker 路径无 HTTP 认证，RLS 上下文经 SecurityContextHolder 注入
     * （TenantSqlInterceptor 仅活动事务生效，P003-M2-3 发现 10），必须开启事务。</p>
     */
    @Transactional
    public boolean validate(UUID batchId, InputStream excelStream) {
        TenantContext ctx = TenantContext.current();
        ImportBatch batch = importJobRepository.findBatchById(ctx.tenantId(), batchId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在"));
        if (!ImportBatch.STATUS_VALIDATING.equals(batch.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "批次状态不允许校验：" + batch.getStatus());
        }

        ParseOutcome outcome = parseAndValidate(ctx.tenantId(), excelStream);

        // summary（契约 ImportBatchSummary：created/updated/conflicts）
        int conflicts = outcome.errors().isEmpty() ? 0
                : (int) outcome.errors().stream().map(ImportError::getRowNo).distinct().count();
        int created = 0;
        int updated = 0;
        for (ValidatedRow row : outcome.rows()) {
            boolean exists = ledgerQueryService.findUnitByCode(ctx.tenantId(), row.unitNo()).isPresent();
            if (exists) {
                updated++;
            } else {
                created++;
            }
        }
        String summary = "{\"created\":" + created + ",\"updated\":" + updated
                + ",\"conflicts\":" + conflicts + "}";

        // 错误集替换（错误列表始终反映当前校验结果；重新校验不保留旧报告行）
        importJobRepository.deleteErrorsByBatch(ctx.tenantId(), batchId);
        for (ImportError error : outcome.errors()) {
            error.setId(UUID.randomUUID());
            error.setBatchId(batchId);
            error.setTenantId(ctx.tenantId());
            error.setCommunityId(ctx.communityId());
            error.setCreatedAt(java.time.Instant.now());
        }
        importJobRepository.insertErrors(outcome.errors());

        boolean pass = outcome.errors().isEmpty();
        batch.setTotalRows(outcome.rows().size() + conflicts);
        batch.setValidRows(outcome.rows().size());
        batch.setErrorCount(outcome.errors().size());
        batch.setSummary(summary);
        batch.setStatus(pass ? ImportBatch.STATUS_READY : ImportBatch.STATUS_INVALID);
        importJobRepository.updateBatch(batch);
        log.info("校验完成 batchId={} total={} errors={} status={}", batchId,
                outcome.rows().size(), outcome.errors().size(), batch.getStatus());
        return pass;
    }

    /**
     * 解析 + 行级校验（不写库）：confirmImport 事务内重解析复用，
     * 保证确认数据与最新校验一致（P003-M2-3 步骤 6 实现注记）。
     */
    public ParseOutcome parseAndValidate(UUID tenantId, InputStream excelStream) {
        List<ImportError> errors = new ArrayList<>();
        ParseResult parsed = parse(excelStream, errors);
        if (!ImportFileService.TEMPLATE_VERSION.equals(parsed.templateVersion())) {
            errors.add(error(1, "模板版本", "TEMPLATE_VERSION_UNSUPPORTED",
                    "模板版本 " + parsed.templateVersion() + " 不受支持，请下载最新模板",
                    "重新下载模板后填写数据"));
        }

        // Excel 内重复房屋编号（不同错误来源区分 message，spec 步骤 5）
        Map<String, Integer> unitRowIndex = new HashMap<>();
        for (ExcelRow row : parsed.rows()) {
            if (row.unitNo() != null && unitRowIndex.containsKey(row.unitNo())) {
                errors.add(error(row.rowNo(), "房屋编号", "DUPLICATE_UNIT",
                        "房屋编号 " + row.unitNo() + " 在 Excel 内重复，见第 "
                                + unitRowIndex.get(row.unitNo()) + " 行",
                        "删除重复行或修改房屋编号"));
            } else if (row.unitNo() != null) {
                unitRowIndex.put(row.unitNo(), row.rowNo());
            }
        }

        for (ExcelRow row : parsed.rows()) {
            validateRow(tenantId, row, errors);
        }

        List<Integer> errorRows = errors.stream().map(ImportError::getRowNo).distinct().toList();
        List<ValidatedRow> validRows = parsed.rows().stream()
                .filter(r -> !errorRows.contains(r.rowNo()))
                .map(r -> new ValidatedRow(
                        r.rowNo(),
                        r.buildingName().trim(),
                        r.buildingCode() == null ? null : r.buildingCode().trim(),
                        r.unitNo().trim(),
                        new BigDecimal(r.area().trim()),
                        r.remark() == null ? null : r.remark().trim(),
                        r.contactName().trim(),
                        r.phone().trim(),
                        isPrimaryPayer(r.primaryPayer())))
                .toList();
        return new ParseOutcome(parsed.templateVersion(), validRows, errors);
    }

    private static boolean isPrimaryPayer(String raw) {
        return raw != null && "Y".equalsIgnoreCase(raw.trim());
    }

    // ---------- 行级校验 ----------

    private void validateRow(UUID tenantId, ExcelRow row, List<ImportError> errors) {
        // 必填（REQUIRED_FIELD）
        if (isBlank(row.buildingName())) {
            errors.add(error(row.rowNo(), "楼栋名称", "REQUIRED_FIELD",
                    "楼栋名称为必填项", "填写楼栋名称"));
        }
        if (isBlank(row.unitNo())) {
            errors.add(error(row.rowNo(), "房屋编号", "REQUIRED_FIELD",
                    "房屋编号为必填项", "填写房屋编号"));
        }
        if (isBlank(row.area())) {
            errors.add(error(row.rowNo(), "面积", "REQUIRED_FIELD",
                    "面积为必填项", "填写面积"));
        } else if (!validArea(row.area())) {
            errors.add(error(row.rowNo(), "面积", "INVALID_AREA",
                    "面积必须为正数、最多 2 位小数且不超过 99999999.99，收到：" + row.area(),
                    "填写合法面积"));
        }
        if (isBlank(row.contactName())) {
            errors.add(error(row.rowNo(), "联系人姓名", "REQUIRED_FIELD",
                    "联系人姓名（联系人）为必填项", "填写联系人姓名"));
        }
        if (isBlank(row.phone())) {
            errors.add(error(row.rowNo(), "手机号", "REQUIRED_FIELD",
                    "手机号为必填项", "填写手机号"));
        } else if (!PHONE_PATTERN.matcher(row.phone()).matches()) {
            errors.add(error(row.rowNo(), "手机号", "INVALID_PHONE",
                    "手机号格式不正确：" + row.phone(), "填写 11 位大陆手机号（1 开头）"));
        }

        // 责任人列（Y/N 大小写不敏感，空视为 N，其他 INVALID_FORMAT）
        String payer = row.primaryPayer();
        if (payer != null && !payer.isBlank()
                && !"Y".equalsIgnoreCase(payer.trim()) && !"N".equalsIgnoreCase(payer.trim())) {
            errors.add(error(row.rowNo(), "主要缴费责任人", "INVALID_FORMAT",
                    "责任人标记只能为 Y 或 N，收到：" + payer, "填写 Y 或 N"));
        }

        // 楼栋归属（楼栋名称非空但库中不存在 → 校验通过，confirm 时创建；
        // "无归属楼栋" = 名称为空，已由必填拦截）
        if (!isBlank(row.buildingName()) && !isBlank(row.buildingCode())) {
            ledgerQueryService.findBuildingByCode(tenantId, row.buildingCode())
                    .ifPresent(existing -> {
                        if (!existing.name().equals(row.buildingName())) {
                            errors.add(error(row.rowNo(), "楼栋编码", "DUPLICATE_BUILDING_CODE",
                                    "楼栋编码 " + row.buildingCode() + " 已被其他楼栋（"
                                            + existing.name() + "）使用",
                                    "修改楼栋编码或删除该编码"));
                        }
                    });
        }

        // 重复房屋（与现有数据重复，message 与 Excel 内重复区分，spec 步骤 5）
        if (!isBlank(row.unitNo())
                && ledgerQueryService.findUnitByCode(tenantId, row.unitNo()).isPresent()) {
            errors.add(error(row.rowNo(), "房屋编号", "DUPLICATE_UNIT",
                    "房屋编号 " + row.unitNo() + " 与现有房屋重复",
                    "修改房屋编号，或确认该房屋数据已存在"));
        }

        // 重复账号（仅库中已有 owner_account；同一手机号多行是同一账号多房屋，合法）
        if (!isBlank(row.phone()) && PHONE_PATTERN.matcher(row.phone()).matches()
                && ownerAccountWriteService.findByPhone(tenantId, row.phone()).isPresent()) {
            errors.add(error(row.rowNo(), "手机号", "DUPLICATE_ACCOUNT",
                    "手机号 " + row.phone() + " 已存在业主账号",
                    "该账号已存在，删除本行或改用其他手机号"));
        }
        // 决策 8 行级校验（INV-015）：手机号命中现有联系人且该联系人已有账号（含停用）
        // → 行级 DUPLICATE_ACCOUNT；与 phone 重复检查互补（不同手机号同一联系人场景）
        if (!isBlank(row.phone()) && PHONE_PATTERN.matcher(row.phone()).matches()) {
            ledgerQueryService.findContactByPhone(tenantId, row.phone())
                    .map(PropertyLedgerBriefs.ContactBrief::id)
                    .filter(contactId -> ownerAccountWriteService.findByContactId(tenantId, contactId).isPresent())
                    .ifPresent(contactId -> errors.add(error(row.rowNo(), "联系人", "DUPLICATE_ACCOUNT",
                            "联系人（手机号 " + row.phone() + "）已有业主账号（一个联系人最多一个账号，含停用）",
                            "该联系人已有账号，删除本行或确认后复用原账号")));
        }
    }

    // ---------- 流式解析（XSSF SAX 事件模型） ----------

    private ParseResult parse(InputStream excelStream, List<ImportError> errors) {
        List<ExcelRow> rows = new ArrayList<>();
        String[] versionHolder = new String[1];
        try (OPCPackage pkg = OPCPackage.open(excelStream)) {
            XSSFReader reader = new XSSFReader(pkg);
            StylesTable styles = reader.getStylesTable();
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            XSSFSheetXMLHandler.SheetContentsHandler contents = new XSSFSheetXMLHandler.SheetContentsHandler() {
                private final String[] cells = new String[9];
                private int currentRow = -1;

                @Override
                public void startRow(int rowNum) {
                    currentRow = rowNum;
                    java.util.Arrays.fill(cells, null);
                }

                @Override
                public void endRow(int rowNum) {
                    // 模板版本单元格在表头行（Row 0 / Excel 显示第 1 行的 I 列），
                    // 必须先于 currentRow <= 0 的跳过读取（P003-M2-3 发现 7）
                    if (currentRow == 0 && cells[COL_TEMPLATE_VERSION] != null) {
                        versionHolder[0] = cells[COL_TEMPLATE_VERSION].trim();
                    }
                    if (currentRow <= 0) {
                        return;
                    }
                    if (isEmptyRow(cells)) {
                        return;
                    }
                    rows.add(new ExcelRow(
                            currentRow + 1, // Excel 显示行号（表头为第 1 行，数据从第 2 行起）
                            cells[COL_BUILDING_NAME],
                            cells[COL_BUILDING_CODE],
                            cells[COL_UNIT_NO],
                            cells[COL_AREA],
                            cells[COL_REMARK],
                            cells[COL_CONTACT_NAME],
                            cells[COL_PHONE],
                            cells[COL_PRIMARY_PAYER]));
                }

                @Override
                public void cell(String cellReference, String formattedValue, XSSFComment comment) {
                    if (currentRow < 0 || cellReference == null) {
                        return;
                    }
                    int col = columnIndex(cellReference);
                    if (col >= 0 && col < cells.length) {
                        cells[col] = formattedValue;
                    }
                }
            };
            InputStream sheetStream = firstSheet(reader);
            try (sheetStream) {
                // formulasNotResults=true：公式单元格按公式文本处理（模板为纯值填写，
                // 公式文本会被字段校验判非法）；DataFormatter(Locale.ROOT) 必须显式传入：
                // 数值单元格（如面积 89.5）经 formatRawCellContents 格式化，
                // null 会触发 NPE（P003-M2-3 发现 11：真实数值单元格复现）
                XSSFSheetXMLHandler handler = new XSSFSheetXMLHandler(styles, strings, contents,
                        new DataFormatter(Locale.ROOT), true);
                XMLReader parser = org.apache.poi.util.XMLHelper.newXMLReader();
                parser.setContentHandler(handler);
                parser.parse(new InputSource(sheetStream));
            }
        } catch (Exception ex) {
            throw new BusinessException("INVALID_FILE", HttpStatus.BAD_REQUEST,
                    "Excel 解析失败：" + ex.getMessage());
        }
        return new ParseResult(versionHolder[0] == null ? "" : versionHolder[0], rows);
    }

    private static InputStream firstSheet(XSSFReader reader) throws Exception {
        XSSFReader.SheetIterator it = (XSSFReader.SheetIterator) reader.getSheetsData();
        return it.next();
    }

    /** 从单元格引用（如 B12）解析列索引。 */
    private static int columnIndex(String cellReference) {
        int idx = 0;
        for (int i = 0; i < cellReference.length(); i++) {
            char c = cellReference.charAt(i);
            if (c < 'A' || c > 'Z') {
                break;
            }
            idx = idx * 26 + (c - 'A' + 1);
        }
        return idx - 1;
    }

    private static boolean isEmptyRow(String[] cells) {
        for (String cell : cells) {
            if (cell != null && !cell.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 面积：正数、最多 2 位小数、≤99999999.99（NUMERIC(10,2) 上限）。 */
    private static boolean validArea(String raw) {
        try {
            BigDecimal area = new BigDecimal(raw.trim());
            return area.signum() > 0
                    && area.scale() <= 2
                    && area.compareTo(AREA_MAX) <= 0;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static ImportError error(int rowNo, String field, String code,
                                     String message, String suggestion) {
        ImportError error = new ImportError();
        error.setRowNo(rowNo);
        error.setField(field);
        error.setErrorCode(code);
        error.setMessage(message);
        error.setSuggestion(suggestion);
        return error;
    }

    /** 解析结果（模板版本 + 数据行）。 */
    private record ParseResult(String templateVersion, List<ExcelRow> rows) {
    }

    /** 解析 + 行级校验结果（不写库；confirm 重解析复用）。 */
    public record ParseOutcome(String templateVersion, List<ValidatedRow> rows, List<ImportError> errors) {
    }

    /** 校验通过的数据行（面积/责任人已解析为强类型；confirm 整批写入依据）。 */
    public record ValidatedRow(int rowNo, String buildingName, String buildingCode, String unitNo,
                               BigDecimal area, String remark, String contactName, String phone,
                               boolean primaryPayer) {
    }

    /** 单行数据（列序与模板一致；行号从 1 开始计数 Excel 数据行）。 */
    private record ExcelRow(int rowNo, String buildingName, String buildingCode, String unitNo,
                            String area, String remark, String contactName, String phone,
                            String primaryPayer) {
    }
}
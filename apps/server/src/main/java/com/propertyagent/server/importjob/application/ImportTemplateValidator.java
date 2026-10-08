package com.propertyagent.server.importjob.application;

import com.propertyagent.server.importjob.dto.ImportMappingPreviewColumn;
import com.propertyagent.server.importjob.dto.ImportMappingPreviewResponse;
import com.propertyagent.server.shared.BusinessException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 导入固定模板结构校验（FR-ADM-007/AC-046，System Design §11.2）。
 *
 * <p>只解析首个工作表的表头行（Excel 第 1 行）：读取 A–H 八个列头与 I1 版本格，
 * 并检查 I1 之后是否存在额外列；不读取、不保留任何数据行。预检
 * （{@link #preview}）与正式上传（{@link #assertSupportedTemplate}）共用同一判定，
 * 避免两份规则漂移。</p>
 *
 * <p>无持久副作用：不写对象存储、数据库、批次、任务、错误或审计，也不记录
 * 文件名、原始表头、单元格或请求体（NFR-SEC-002 日志脱敏）。</p>
 */
@Service
public class ImportTemplateValidator {

    /** 版本单元格列索引（I 列，0-based；紧随 8 个表头列之后）。 */
    private static final int VERSION_CELL_INDEX = ImportFileService.TEMPLATE_HEADERS.length;

    /** 契约问题码（ImportMappingPreviewResponse.issues enum）。 */
    static final String ISSUE_TEMPLATE_VERSION_UNSUPPORTED = "TEMPLATE_VERSION_UNSUPPORTED";
    static final String ISSUE_HEADERS_MISMATCH = "HEADERS_MISMATCH";

    private static final Logger log = LoggerFactory.getLogger(ImportTemplateValidator.class);

    private final ImportFileService importFileService;

    public ImportTemplateValidator(ImportFileService importFileService) {
        this.importFileService = importFileService;
    }

    /**
     * 映射预检：基础文件边界（扩展名/大小/PK 头）→ 解析固定模板结构 → 组装固定 8 列响应。
     *
     * <p>文件为空/非 .xlsx/超 10 MiB/签名或解析失败统一 400 {@code INVALID_FILE}；
     * 可解析但版本或列头不符返回 200 与 {@code supported=false}。</p>
     */
    public ImportMappingPreviewResponse preview(MultipartFile file) {
        importFileService.validateUpload(file);
        return assemble(readStructure(file));
    }

    /**
     * 正式上传前置结构校验：不支持模板时抛 400 {@code UNSUPPORTED_TEMPLATE}。
     *
     * <p>调用方必须在任何持久副作用（对象存储写入、ImportBatch 插入、
     * WorkflowTask 入队）之前调用，保证不支持文件零新增。</p>
     */
    public void assertSupportedTemplate(MultipartFile file) {
        TemplateStructure structure = readStructure(file);
        if (!isSupported(structure)) {
            throw new BusinessException("UNSUPPORTED_TEMPLATE", HttpStatus.BAD_REQUEST,
                    "模板版本或列头结构与 V1 固定模板不匹配，请重新下载模板");
        }
    }

    // ---------- 解析（只读表头行，遇数据行即停止） ----------

    private TemplateStructure readStructure(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return parseStructure(in);
        } catch (IOException ex) {
            throw invalidFile();
        }
    }

    private TemplateStructure parseStructure(InputStream excelStream) {
        Map<Integer, String> headerCells = new TreeMap<>();
        boolean[] extraColumns = {false};
        try (OPCPackage pkg = OPCPackage.open(excelStream)) {
            XSSFReader reader = new XSSFReader(pkg);
            StylesTable styles = reader.getStylesTable();
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            XSSFSheetXMLHandler.SheetContentsHandler contents =
                    new XSSFSheetXMLHandler.SheetContentsHandler() {
                        @Override
                        public void startRow(int rowNum) {
                            // 表头即第 1 行；其后任意行（数据行）都无需解析
                            if (rowNum > 0) {
                                throw new StopParsing();
                            }
                        }

                        @Override
                        public void endRow(int rowNum) {
                            // 表头行无需额外处理
                        }

                        @Override
                        public void cell(String cellReference, String formattedValue, XSSFComment comment) {
                            if (cellReference == null || formattedValue == null || formattedValue.isBlank()) {
                                return;
                            }
                            int col = columnIndex(cellReference);
                            if (col < 0) {
                                return;
                            }
                            // I1 之后（J 列及更远）出现任何非空单元格即额外列
                            if (col > VERSION_CELL_INDEX) {
                                extraColumns[0] = true;
                                return;
                            }
                            headerCells.put(col, formattedValue);
                        }
                    };
            try (InputStream sheetStream = firstSheet(reader)) {
                // DataFormatter(Locale.ROOT) 必须显式传入：数值单元格格式化时 null 会 NPE
                XSSFSheetXMLHandler handler = new XSSFSheetXMLHandler(styles, strings, contents,
                        new DataFormatter(Locale.ROOT), true);
                XMLReader parser = XMLHelper.newXMLReader();
                parser.setContentHandler(handler);
                parser.parse(new InputSource(sheetStream));
            }
        } catch (StopParsing ex) {
            // 正常结束：只取表头行
        } catch (Exception ex) {
            log.debug("导入模板结构预检解析失败（不记录文件名/内容）");
            throw invalidFile();
        }

        String version = headerCells.get(VERSION_CELL_INDEX);
        List<String> headers = new ArrayList<>();
        for (int i = 0; i < ImportFileService.TEMPLATE_HEADERS.length; i++) {
            headers.add(headerCells.get(i));
        }
        return new TemplateStructure(version == null ? null : version.trim(), headers, extraColumns[0]);
    }

    private static InputStream firstSheet(XSSFReader reader) throws Exception {
        XSSFReader.SheetIterator it = (XSSFReader.SheetIterator) reader.getSheetsData();
        return it.next();
    }

    /** 从单元格引用（如 B12）解析列索引；无法识别返回 -1。 */
    private static int columnIndex(String cellReference) {
        int idx = 0;
        int i = 0;
        for (; i < cellReference.length(); i++) {
            char c = cellReference.charAt(i);
            if (c < 'A' || c > 'Z') {
                break;
            }
            idx = idx * 26 + (c - 'A' + 1);
        }
        return i == 0 || idx == 0 ? -1 : idx - 1;
    }

    // ---------- 判定与组装 ----------

    private ImportMappingPreviewResponse assemble(TemplateStructure structure) {
        List<ImportMappingPreviewColumn> columns = new ArrayList<>();
        boolean headersMatch = !structure.extraColumns();
        for (int i = 0; i < ImportFileService.TEMPLATE_HEADERS.length; i++) {
            String expected = ImportFileService.TEMPLATE_HEADERS[i];
            boolean matched = expected.equals(structure.headers().get(i));
            if (!matched) {
                headersMatch = false;
            }
            columns.add(new ImportMappingPreviewColumn(i + 1, expected, matched));
        }
        boolean versionMatches = ImportFileService.TEMPLATE_VERSION.equals(structure.version());

        List<String> issues = new ArrayList<>();
        if (!versionMatches) {
            issues.add(ISSUE_TEMPLATE_VERSION_UNSUPPORTED);
        }
        if (!headersMatch) {
            issues.add(ISSUE_HEADERS_MISMATCH);
        }
        return new ImportMappingPreviewResponse(
                versionMatches && headersMatch,
                structure.version(),
                columns,
                issues);
    }

    private boolean isSupported(TemplateStructure structure) {
        if (structure.extraColumns() || !ImportFileService.TEMPLATE_VERSION.equals(structure.version())) {
            return false;
        }
        for (int i = 0; i < ImportFileService.TEMPLATE_HEADERS.length; i++) {
            if (!ImportFileService.TEMPLATE_HEADERS[i].equals(structure.headers().get(i))) {
                return false;
            }
        }
        return true;
    }

    private static BusinessException invalidFile() {
        return new BusinessException("INVALID_FILE", HttpStatus.BAD_REQUEST,
                "文件内容不是有效的 V1 模板（.xlsx）");
    }

    /** 表头行结构（版本格 + A–H 列头 + 是否存在额外列）；不保留数据行。 */
    private record TemplateStructure(String version, List<String> headers, boolean extraColumns) {
    }

    /** 解析控制流中断：已取到表头行，无需继续读数据行。 */
    private static final class StopParsing extends RuntimeException {
    }
}

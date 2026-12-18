package io.metersphere.functional.excel.util;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.event.AnalysisEventListener;
import io.metersphere.functional.excel.constants.FunctionalCaseImportFiled;
import io.metersphere.sdk.exception.MSException;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Only worksheets with a supported case-name header enter the case parser. */
public final class FunctionalCaseWorkbookSheets {
    private FunctionalCaseWorkbookSheets() { }

    public static List<Integer> select(MultipartFile file, long deadline) throws IOException {
        return inspect(file,deadline).cases();
    }

    public record Selection(List<Integer> cases, List<Integer> requirements) {}

    public static Selection inspect(MultipartFile file, long deadline) throws IOException {
        List<com.alibaba.excel.read.metadata.ReadSheet> sheets;
        try (var reader = EasyExcel.read(file.getInputStream()).build()) {
            sheets = List.copyOf(reader.excelExecutor().sheetList());
        }
        if (sheets.size() > 100) throw new MSException("IMPORT_WORKSHEET_LIMIT");
        var selected = new ArrayList<Integer>();
        var requirements = new ArrayList<Integer>();
        for (var descriptor : sheets) {
            int sheet = descriptor.getSheetNo();
            // A declaration may itself have a case-name column. Sheet identity takes precedence.
            String name = java.util.Objects.toString(descriptor.getSheetName(),"").strip();
            if ("测试数据需求".equals(name)) {
                requirements.add(sheet);
                continue;
            }
            if (System.nanoTime() > deadline) throw new MSException("IMPORT_PARSE_LIMIT");
            var header = new HeaderProbe();
            try (var input = file.getInputStream()) {
                EasyExcel.read(input, header).headRowNumber(1).sheet(sheet).doRead();
            }
            if (header.caseSheet) selected.add(sheet);
        }
        if (selected.isEmpty()) throw new MSException("IMPORT_CASE_SHEET_NOT_FOUND");
        return new Selection(List.copyOf(selected),List.copyOf(requirements));
    }

    private static final class HeaderProbe extends AnalysisEventListener<Map<Integer,String>> {
        private boolean headerRead;
        private boolean caseSheet;
        @Override public void invokeHeadMap(Map<Integer,String> head, AnalysisContext context) {
            headerRead = true;
            caseSheet = head.values().stream().anyMatch(FunctionalCaseImportFiled.NAME.getFiledLangMap().values()::contains);
        }
        @Override public boolean hasNext(AnalysisContext context) { return !headerRead; }
        @Override public void invoke(Map<Integer,String> row, AnalysisContext context) { }
        @Override public void doAfterAllAnalysed(AnalysisContext context) { }
    }
}

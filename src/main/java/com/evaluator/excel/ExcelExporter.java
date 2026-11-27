package com.evaluator.excel;

import com.evaluator.db.ExamRepository;
import com.evaluator.db.ResultRepository;
import com.evaluator.db.RubricRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.model.Exam;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.Rubric;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The class marks sheet (.xlsx): one row per student, one column per question, then total,
 * percentage and status. Header row styled and frozen, columns auto-sized.
 */
public class ExcelExporter {

    private final ExamRepository exams;
    private final RubricRepository rubrics;
    private final SheetJobRepository jobs;
    private final ResultRepository results;

    public ExcelExporter(ExamRepository exams, RubricRepository rubrics, SheetJobRepository jobs,
                         ResultRepository results) {
        this.exams = exams;
        this.rubrics = rubrics;
        this.jobs = jobs;
        this.results = results;
    }

    /** "Internal_Test_1_marks.xlsx". */
    public static String fileName(Exam exam) {
        return exam.name().replaceAll("[\\\\/:*?\"<>|]", "").trim().replaceAll("\\s+", "_") + "_marks.xlsx";
    }

    /** Writes the marks sheet and returns the number of student rows. */
    public int export(long examId, Path out) throws IOException {
        Exam exam = exams.findById(examId).orElseThrow();
        Rubric rubric = rubrics.load(examId);
        List<SheetJob> sheets = jobs.findByExam(examId).stream()
                .filter(j -> j.status() == SheetStatus.READY_FOR_REVIEW || j.status() == SheetStatus.APPROVED)
                .sorted(Comparator.comparing((SheetJob j) -> j.usn() == null ? "~" : j.usn())
                        .thenComparing(SheetJob::displayName))
                .toList();

        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Marks");
            CellStyle header = headerStyle(wb);
            CellStyle number = wb.createCellStyle();
            number.setDataFormat(wb.createDataFormat().getFormat("0.0#"));
            CellStyle percent = wb.createCellStyle();
            percent.setDataFormat(wb.createDataFormat().getFormat("0.0\"%\""));

            // Row 0: title. Row 1: header. Data from row 2.
            Row title = sheet.createRow(0);
            title.createCell(0).setCellValue(exam.name() + "  (" + exam.subject() + ")");
            Row head = sheet.createRow(1);
            String[] fixed = {"USN", "Student"};
            int col = 0;
            for (String h : fixed) {
                cell(head, col++, h, header);
            }
            for (Question q : rubric.questions()) {
                cell(head, col++, "Q" + q.label() + " (" + fmt(q.maxMarks()) + ")", header);
            }
            cell(head, col++, "Total (" + fmt(rubric.totalMarks()) + ")", header);
            cell(head, col++, "Percentage", header);
            cell(head, col, "Status", header);

            int rowIndex = 2;
            for (SheetJob job : sheets) {
                Map<String, QuestionResult> byLabel = results.findBySheet(job.id()).stream()
                        .collect(Collectors.toMap(QuestionResult::questionLabel, Function.identity(), (a, b) -> a));
                Row row = sheet.createRow(rowIndex++);
                int c = 0;
                row.createCell(c++).setCellValue(job.usn() == null ? "" : job.usn());
                row.createCell(c++).setCellValue(job.studentName() == null ? "" : job.studentName());
                double total = 0;
                for (Question q : rubric.questions()) {
                    QuestionResult r = byLabel.get(q.label());
                    double marks = r == null ? 0 : r.awarded();
                    total += marks;
                    Cell cell = row.createCell(c++);
                    cell.setCellValue(marks);
                    cell.setCellStyle(number);
                }
                Cell t = row.createCell(c++);
                t.setCellValue(total);
                t.setCellStyle(number);
                Cell p = row.createCell(c++);
                p.setCellValue(rubric.totalMarks() <= 0 ? 0 : 100 * total / rubric.totalMarks());
                p.setCellStyle(percent);
                row.createCell(c).setCellValue(job.status() == SheetStatus.APPROVED ? "Approved" : "Not yet reviewed");
            }

            sheet.createFreezePane(0, 2);   // title and header stay visible when scrolling
            for (int i = 0; i <= col; i++) {
                sheet.autoSizeColumn(i);
            }
            Files.createDirectories(out.toAbsolutePath().getParent());
            try (OutputStream os = Files.newOutputStream(out)) {
                wb.write(os);
            }
        }
        return sheets.size();
    }

    private static CellStyle headerStyle(XSSFWorkbook wb) {
        CellStyle s = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        f.setColor(IndexedColors.WHITE.getIndex());
        s.setFont(f);
        s.setFillForegroundColor(IndexedColors.ROYAL_BLUE.getIndex());
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        s.setBorderBottom(BorderStyle.THIN);
        return s;
    }

    private static void cell(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(value);
        c.setCellStyle(style);
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}

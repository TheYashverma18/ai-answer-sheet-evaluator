package com.evaluator.analytics;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.db.Database;
import com.evaluator.model.Exam;
import com.evaluator.model.QuestionType;
import com.evaluator.model.SheetJob;
import com.evaluator.review.DemoDataService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Analytics and the Excel export on the graded demo data (Asha 20, Rahul 5.5, Meera 1 out of 25). */
class AnalyticsAndExcelTest {

    @TempDir
    Path temp;
    private AppContext ctx;
    private Exam exam;

    @BeforeEach
    void setUp() throws Exception {
        Properties p = new Properties();
        p.setProperty("data.dir", temp.resolve("data").toString());
        p.setProperty("ai.mockDelayMs", "0");
        p.setProperty("ai.mockMode", "true");   // tests never call the real API
        ctx = AppContext.createWith(AppConfig.withOverrides(p), Database.openInMemory("an-" + UUID.randomUUID()));
        exam = new DemoDataService(ctx).load();
    }

    @AfterEach
    void tearDown() {
        ctx.close();
    }

    private SheetJob sheet(String usn) {
        return ctx.sheetJobs().findByExam(exam.id()).stream().filter(j -> usn.equals(j.usn())).findFirst().orElseThrow();
    }

    @Test
    void summaryCardsAndAverages() {
        ClassStats s = ctx.analyticsService().stats(exam.id());

        assertEquals(3, s.sheetsChecked());
        assertEquals(0, s.sheetsApproved());
        assertEquals(25.0, s.maxTotal());
        assertEquals((20 + 5.5 + 1) / 3.0, s.average(), 0.001);
        assertEquals(20.0, s.highest());
        assertEquals(1.0, s.lowest());
        // Q3 (code): only Asha answered it (5/5) -> class average 5/3.
        ClassStats.QuestionAverage q3 = s.questionAverages().stream().filter(q -> q.label().equals("3")).findFirst().orElseThrow();
        assertEquals(5.0 / 3, q3.average(), 0.001);
    }

    @Test
    void distributionCountsEveryStudentOnce() {
        ClassStats s = ctx.analyticsService().stats(exam.id());

        assertEquals(10, s.distribution().size());
        assertEquals(3, s.distribution().stream().mapToInt(ClassStats.Bin::students).sum());
        assertEquals(1, s.distribution().get(8).students(), "Asha 80% falls in 80-90%");
        assertEquals(2, s.distribution().get(0).students() + s.distribution().get(2).students(), "4% and 22%");
    }

    @Test
    void weakestQuestionsAndTopics() {
        ClassStats s = ctx.analyticsService().stats(exam.id());

        assertEquals(3, s.weakestQuestions().size());
        assertTrue(s.weakestQuestions().get(0).percent() <= s.weakestQuestions().get(1).percent());
        assertTrue(!s.weakTopics().isEmpty());
        ClassStats.WeakTopic top = s.weakTopics().get(0);
        assertEquals(3, top.outOf());
        assertTrue(top.missedBy() >= 2, "the most-missed point was missed by most of the class");
    }

    @Test
    void agreementMeasuresHowOftenTheTeacherKeptTheAiMarks() {
        long asha = sheet("1RV23CS001").id();
        // Teacher approves Asha's sheet but changes Q4 (diagram) from 3 to 4.
        ctx.reviewService().setPointMarks(asha, "4", 2, 1);
        ctx.reviewService().approve(asha);

        ClassStats.Agreement a = ctx.analyticsService().stats(exam.id()).agreement();

        assertEquals(6, a.questions(), "Asha's 6 questions were reviewed");
        assertEquals(100.0 * 5 / 6, a.agreementPercent(), 0.01, "kept the AI's marks on 5 of 6");
        assertEquals(1.0 / 6, a.averageChange(), 0.001);
        assertEquals("DIAGRAM", a.mostChangedType());
        assertTrue(a.sentence().contains("83%") && a.sentence().contains("DIAGRAM"), a.sentence());
        ClassStats.TypeAgreement diagram = a.byType().stream().filter(t -> t.type() == QuestionType.DIAGRAM)
                .findFirst().orElseThrow();
        assertEquals(0.0, diagram.agreementPercent());
    }

    @Test
    void agreementIsEmptyUntilSomethingIsReviewed() {
        ClassStats.Agreement a = ctx.analyticsService().stats(exam.id()).agreement();

        assertEquals(0, a.questions());
        assertTrue(a.sentence().startsWith("No reviewed sheets yet"));
    }

    @Test
    void excelHasOneRowPerStudentAFrozenHeaderAndTheTeachersMarks() throws Exception {
        long asha = sheet("1RV23CS001").id();
        ctx.reviewService().setPointMarks(asha, "1", 1, 1.5);   // 20 -> 21
        ctx.reviewService().approve(asha);
        Path out = temp.resolve("marks.xlsx");

        int rows = ctx.excelExporter().export(exam.id(), out);

        assertEquals(3, rows);
        try (InputStream in = Files.newInputStream(out); Workbook wb = new XSSFWorkbook(in)) {
            Sheet sheet = wb.getSheetAt(0);
            assertNotNull(sheet.getPaneInformation(), "header is frozen");
            Row header = sheet.getRow(1);
            assertEquals("USN", header.getCell(0).getStringCellValue());
            assertEquals("Q1 (5)", header.getCell(2).getStringCellValue());
            assertEquals("Total (25)", header.getCell(8).getStringCellValue());
            assertEquals("Status", header.getCell(10).getStringCellValue());

            Row first = sheet.getRow(2);   // sorted by USN: Asha first
            assertEquals("1RV23CS001", first.getCell(0).getStringCellValue());
            assertEquals(21.0, first.getCell(8).getNumericCellValue(), 0.001, "teacher's edited total");
            assertEquals(84.0, first.getCell(9).getNumericCellValue(), 0.001);
            assertEquals("Approved", first.getCell(10).getStringCellValue());
            assertEquals("Not yet reviewed", sheet.getRow(3).getCell(10).getStringCellValue());
        }
        assertEquals("Demo_Data_Structures_&_OOP,_Internal_Test_1_marks.xlsx",
                com.evaluator.excel.ExcelExporter.fileName(exam));
    }
}

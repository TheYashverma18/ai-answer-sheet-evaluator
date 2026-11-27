package com.evaluator.tools;

import com.evaluator.ai.AiClient;
import com.evaluator.ai.AiResult;
import com.evaluator.ai.GeminiAiClient;
import com.evaluator.ai.PromptLoader;
import com.evaluator.config.AppConfig;
import com.evaluator.grading.RubricService;
import com.evaluator.pdf.PdfRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Dev tool: makes exactly two live Gemini calls with the sample data and saves the raw replies
 * to target/probe, to debug prompts and schemas cheaply:
 * <ol>
 *   <li>rubric generation from sample-data/exam</li>
 *   <li>transcription of one page of one sample sheet</li>
 * </ol>
 * Args: [model] [sheet] [page], e.g. {@code gemini-3.6-flash 1RV23CS001_Asha_Rao 2}.
 */
public final class GeminiProbe {

    private GeminiProbe() {
    }

    public static void main(String[] args) throws Exception {
        String model = args.length > 0 ? args[0] : null;
        String sheet = args.length > 1 ? args[1] : "1RV23CS001_Asha_Rao";
        int page = args.length > 2 ? Integer.parseInt(args[2]) : 2;
        Properties p = new Properties();
        if (model != null) {
            p.setProperty("gemini.model", model);
        }
        AppConfig config = AppConfig.withOverrides(p);
        AiClient ai = new GeminiAiClient(config, new PromptLoader());
        PdfRenderer renderer = new PdfRenderer(config.renderDpi(), config.renderMaxLongEdge());
        Path out = Path.of("target", "probe");
        Files.createDirectories(out);
        System.out.println("Model: " + ai.modelName());

        // 1. Rubric
        List<AiClient.PageImage> paper = render(renderer, Path.of("sample-data/exam/question-paper.pdf"));
        List<AiClient.PageImage> key = render(renderer, Path.of("sample-data/exam/answer-key.pdf"));
        try {
            AiResult<?> r = ai.generateRubric(new AiClient.RubricRequest("Computer Science", "", 25, paper, key,
                    config.getInt("gemini.maxOutputTokens")));
            Files.writeString(out.resolve("rubric.json"), "finish=" + r.finishReason() + "\n" + r.rawJson());
            System.out.println("Rubric reply saved (" + r.rawJson().length() + " chars, finish " + r.finishReason() + ")");
        } catch (Exception e) {
            System.out.println("Rubric call failed: " + e);
        }

        // 2. One page of a sheet
        try (PDDocument doc = PdfRenderer.open(Path.of("sample-data/sheets/" + sheet + ".pdf"))) {
            AiClient.PageImage img = new AiClient.PageImage(page, renderer.renderPage(doc, page - 1));
            String hint = RubricService.questionHint(FixtureSheets.rubric());
            AiResult<?> r = ai.transcribe(new AiClient.TranscriptionRequest(sheet, List.of(img), hint,
                    config.getInt("gemini.maxOutputTokens")));
            Files.writeString(out.resolve("page-" + page + ".json"), "finish=" + r.finishReason() + "\n" + r.rawJson());
            System.out.println("Page " + page + " reply saved (" + r.rawJson().length() + " chars)");
        } catch (Exception e) {
            System.out.println("Transcription call failed: " + e);
        }
    }

    private static List<AiClient.PageImage> render(PdfRenderer renderer, Path pdf) throws Exception {
        List<AiClient.PageImage> pages = new ArrayList<>();
        try (PDDocument doc = PdfRenderer.open(pdf)) {
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                pages.add(new AiClient.PageImage(i + 1, renderer.renderPage(doc, i)));
            }
        }
        return pages;
    }
}

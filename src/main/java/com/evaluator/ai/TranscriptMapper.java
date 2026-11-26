package com.evaluator.ai;

import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.ContentItem;
import com.evaluator.model.ContentType;
import com.evaluator.model.DiagramInfo;
import com.evaluator.model.LabelSource;
import com.evaluator.model.PageTranscript;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Converts Step A's raw AI response into our own model.
 * Also repairs small AI mistakes so the rest of the app can rely on the data:
 * missing or duplicate item IDs, missing enums, out-of-range numbers.
 */
public final class TranscriptMapper {

    private TranscriptMapper() {
    }

    public static PageTranscript toModel(TranscriptionResponse.Page page) {
        int pageNo = page.page();
        List<AnswerBlock> blocks = new ArrayList<>();
        Set<String> usedIds = new HashSet<>();
        List<TranscriptionResponse.Block> dtoBlocks = page.blocks() == null ? List.of() : page.blocks();

        for (int b = 0; b < dtoBlocks.size(); b++) {
            TranscriptionResponse.Block dto = dtoBlocks.get(b);
            String blockId = "p" + pageNo + "-b" + (b + 1);
            List<ContentItem> items = new ArrayList<>();
            List<TranscriptionResponse.Item> dtoItems = dto.items() == null ? List.of() : dto.items();
            for (int i = 0; i < dtoItems.size(); i++) {
                items.add(toItem(dtoItems.get(i), blockId + "-i" + (i + 1), usedIds));
            }
            LabelSource source = dto.labelSource() == null ? LabelSource.UNASSIGNED : dto.labelSource();
            blocks.add(new AnswerBlock(blockId, pageNo, dto.writtenLabel(), dto.guessedQuestion(), source,
                    clamp01(dto.labelConfidence()), dto.continuation(), items));
        }
        return new PageTranscript(pageNo, normaliseRotation(page.rotation()), clamp01(page.legibility()),
                page.answerSheet(), blankToNull(page.studentName()), blankToNull(page.usn()), blocks);
    }

    private static ContentItem toItem(TranscriptionResponse.Item dto, String fallbackId, Set<String> usedIds) {
        // Item IDs must be unique: grading results point back to them.
        String id = (dto.id() == null || dto.id().isBlank() || usedIds.contains(dto.id())) ? fallbackId : dto.id();
        usedIds.add(id);
        DiagramInfo diagram = dto.diagram() == null ? null : new DiagramInfo(dto.diagram().shapeType(),
                dto.diagram().nodes(), dto.diagram().edges(), dto.diagram().labels());
        ContentType type = dto.type() == null ? ContentType.TEXT : dto.type();
        return new ContentItem(id, type, Box.fromList(dto.box2d()), dto.text(), blankToNull(dto.language()),
                diagram, dto.tableRows());
    }

    private static int normaliseRotation(int degrees) {
        int r = ((degrees % 360) + 360) % 360;
        return (r / 90) * 90;   // snap to 0, 90, 180, 270
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}

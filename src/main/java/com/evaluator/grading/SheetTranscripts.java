package com.evaluator.grading;

import com.evaluator.db.TranscriptRepository;
import com.evaluator.db.TranscriptRepository.EditType;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.ContentItem;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.SheetJob;

import java.util.List;
import java.util.Map;

/**
 * Loads a sheet's Step A transcripts with the teacher's fixes applied on top.
 * The cached AI transcript itself is never changed; fixes live in sheet_edit.
 */
public final class SheetTranscripts {

    private SheetTranscripts() {
    }

    public static List<PageTranscript> load(TranscriptRepository repo, SheetJob job) {
        Map<String, String> fixedTexts = repo.findEdits(job.id(), EditType.ITEM_TEXT);
        return repo.findTranscripts(job.fileHash()).stream()
                .map(page -> fixedTexts.isEmpty() ? page : applyFixes(page, fixedTexts))
                .toList();
    }

    /** Teacher block reassignments: block id → question label. */
    public static Map<String, String> assignments(TranscriptRepository repo, SheetJob job) {
        return repo.findEdits(job.id(), EditType.BLOCK_QUESTION);
    }

    private static PageTranscript applyFixes(PageTranscript page, Map<String, String> fixedTexts) {
        List<AnswerBlock> blocks = page.blocks().stream().map(b -> {
            List<ContentItem> items = b.items().stream()
                    .map(i -> fixedTexts.containsKey(i.id()) ? i.withText(fixedTexts.get(i.id())) : i)
                    .toList();
            return new AnswerBlock(b.id(), b.page(), b.writtenLabel(), b.guessedQuestion(), b.labelSource(),
                    b.labelConfidence(), b.continuation(), items);
        }).toList();
        return new PageTranscript(page.page(), page.rotation(), page.legibility(), page.answerSheet(),
                page.studentName(), page.usn(), blocks);
    }
}

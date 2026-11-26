package com.evaluator.pdf;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.ContentItem;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Lookup tables built once per sheet for the PDF writers: which blocks belong to which
 * question (wherever they are on the sheet), where each content item is, and each
 * question's result.
 */
final class SheetIndex {

    /** A content item together with the page and block it is on. */
    record ItemRef(int pageNo, String blockId, ContentItem item) {
    }

    private final Map<String, QuestionResult> results = new HashMap<>();
    private final Map<String, List<AnswerBlock>> blocksByQuestion = new LinkedHashMap<>();
    private final Map<String, ItemRef> items = new HashMap<>();

    SheetIndex(SheetPdfInput in) {
        in.results().forEach(r -> results.put(r.questionLabel().toLowerCase(), r));

        List<AnswerBlock> allBlocks = new ArrayList<>();
        for (SheetPdfInput.PageInput page : in.pages()) {
            allBlocks.addAll(page.blocks());
            for (AnswerBlock block : page.blocks()) {
                for (ContentItem item : block.items()) {
                    items.put(item.id(), new ItemRef(page.pageNo(), block.id(), item));
                }
            }
        }
        // Physical order on the sheet: page first, then top to bottom. This is the order a
        // continued answer is read in, whatever order the student answered the questions.
        allBlocks.sort(Comparator.comparingInt(AnswerBlock::page).thenComparingInt(SheetIndex::topOf));
        for (AnswerBlock block : allBlocks) {
            String label = in.blockQuestions().get(block.id());
            if (label != null) {
                blocksByQuestion.computeIfAbsent(label.toLowerCase(), k -> new ArrayList<>()).add(block);
            }
        }
    }

    /** Top edge of a block in 0..1000, or a large number if it has no valid box (sorts last). */
    static int topOf(AnswerBlock block) {
        Box box = block.boundingBox();
        return box == null ? Integer.MAX_VALUE : box.yMin();
    }

    Optional<QuestionResult> result(String label) {
        return Optional.ofNullable(results.get(label.toLowerCase()));
    }

    QuestionResult resultOrNotAttempted(Question q) {
        return result(q.label()).orElse(QuestionResult.notAttempted(q.label(), q.maxMarks()));
    }

    List<AnswerBlock> blocks(String label) {
        return blocksByQuestion.getOrDefault(label.toLowerCase(), List.of());
    }

    /** Pages where an answer to this question was found, in order. */
    List<Integer> pages(String label) {
        return blocks(label).stream().map(AnswerBlock::page).distinct().sorted().toList();
    }

    /** Page where the answer starts (where the score circle goes), or -1 if not attempted. */
    int startPage(String label) {
        List<AnswerBlock> b = blocks(label);
        return b.isEmpty() ? -1 : b.get(0).page();
    }

    /** The last content item of the answer: a MISSING caret goes at its end. */
    Optional<ItemRef> lastItem(String label) {
        List<AnswerBlock> b = blocks(label);
        for (int i = b.size() - 1; i >= 0; i--) {
            List<ContentItem> blockItems = b.get(i).items();
            if (!blockItems.isEmpty()) {
                return Optional.of(items.get(blockItems.get(blockItems.size() - 1).id()));
            }
        }
        return Optional.empty();
    }

    Optional<ItemRef> item(String itemId) {
        return Optional.ofNullable(items.get(itemId));
    }

    static boolean hasValidBox(ContentItem item) {
        return item.box() != null && item.box().isValid();
    }
}

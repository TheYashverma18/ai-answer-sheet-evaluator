package com.evaluator.model;

import java.time.Instant;
import java.util.Set;

/**
 * One answer sheet in the persistent job queue.
 *
 * @param fileHash  SHA-256 of the PDF; used for duplicate detection and the transcript cache
 * @param lastStep  last finished and saved pipeline step; a restarted job continues after it
 * @param attempts  how many times processing was attempted (for FAILED + retry)
 */
public record SheetJob(long id, long examId, String filePath, String fileHash, String usn,
                       String studentName, NameSource nameSource, SheetStatus status,
                       PipelineStep lastStep, int attempts, String failureReason, int pageCount,
                       Set<Flag> flags, boolean teacherEdited, Instant createdAt, Instant updatedAt) {

    public SheetJob {
        flags = flags == null ? Set.of() : Set.copyOf(flags);
    }

    /** A new queued job (id 0 until saved). */
    public static SheetJob queued(long examId, String filePath, String fileHash, String usn,
                                  String studentName, NameSource nameSource) {
        Instant now = Instant.now();
        return new SheetJob(0, examId, filePath, fileHash, usn, studentName, nameSource,
                SheetStatus.QUEUED, PipelineStep.NONE, 0, null, 0, Set.of(), false, now, now);
    }

    /** Display name for lists, e.g. "Asha Rao (1RV23CS001)". */
    public String displayName() {
        String name = (studentName == null || studentName.isBlank()) ? "(no name)" : studentName;
        return (usn == null || usn.isBlank()) ? name : name + " (" + usn + ")";
    }
}

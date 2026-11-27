package com.evaluator.batch;

import com.evaluator.db.SheetJobRepository;
import com.evaluator.model.Flag;
import com.evaluator.model.NameSource;
import com.evaluator.model.SheetJob;
import com.evaluator.util.FileHasher;
import com.evaluator.util.FileNameParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Adds answer-sheet PDFs to an exam's queue.
 *
 * <ul>
 *   <li>Each PDF is copied into the data folder, so the batch can resume days later even if
 *       the teacher moves the originals.</li>
 *   <li>Same file twice (same SHA-256 hash) → skipped with a note.</li>
 *   <li>Two different files with the same USN → both kept, both flagged for the teacher.</li>
 *   <li>USN and name come from {@code USN_Name.pdf}; otherwise Step A reads them from the sheet.</li>
 *   <li>At most {@code batch.maxSize} sheets per exam.</li>
 * </ul>
 */
public class FileIntake {

    /** What happened to the files the teacher added. */
    public record Result(List<SheetJob> added, List<String> skipped) {
    }

    private final SheetJobRepository jobs;
    private final Path sheetsDir;
    private final int maxBatchSize;

    public FileIntake(SheetJobRepository jobs, Path dataDir, int maxBatchSize) {
        this.jobs = jobs;
        this.sheetsDir = dataDir.resolve("sheets");
        this.maxBatchSize = maxBatchSize;
    }

    /** All PDFs directly inside a folder, sorted by name. */
    public static List<Path> pdfsIn(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(f -> Files.isRegularFile(f) && f.getFileName().toString().toLowerCase().endsWith(".pdf"))
                    .sorted().toList();
        }
    }

    public Result add(long examId, List<Path> files) {
        List<SheetJob> added = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        int count = jobs.findByExam(examId).size();

        for (Path file : files) {
            String name = file.getFileName().toString();
            if (!name.toLowerCase().endsWith(".pdf")) {
                skipped.add(name + ": not a PDF");
                continue;
            }
            if (count >= maxBatchSize) {
                skipped.add(name + ": batch limit of " + maxBatchSize + " sheets reached");
                continue;
            }
            try {
                String hash = FileHasher.sha256(file);
                if (jobs.findByHash(examId, hash).isPresent()) {
                    skipped.add(name + ": already added (same file)");
                    continue;
                }
                Path copy = sheetsDir.resolve("exam-" + examId).resolve(hash.substring(0, 12) + "_" + name);
                Files.createDirectories(copy.getParent());
                Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);

                FileNameParser.Student student = FileNameParser.parse(name).orElse(null);
                SheetJob job = jobs.insert(SheetJob.queued(examId, copy.toString(), hash,
                        student == null ? null : student.usn(), student == null ? null : student.name(),
                        student == null ? NameSource.UNKNOWN : NameSource.FILE_NAME));
                if (student != null) {
                    flagDuplicateUsn(examId, job);
                }
                added.add(jobs.findById(job.id()).orElseThrow());
                count++;
            } catch (IOException e) {
                skipped.add(name + ": could not be read (" + e.getMessage() + ")");
            }
        }
        return new Result(added, skipped);
    }

    /** Another file with the same USN: keep both, flag both for the teacher. */
    private void flagDuplicateUsn(long examId, SheetJob job) {
        List<SheetJob> sameUsn = jobs.findByUsn(examId, job.usn());
        if (sameUsn.size() < 2) {
            return;
        }
        for (SheetJob j : sameUsn) {
            Set<Flag> flags = EnumSet.noneOf(Flag.class);
            flags.addAll(j.flags());
            flags.add(Flag.DUPLICATE_USN);
            jobs.updateFlags(j.id(), flags);
        }
    }
}

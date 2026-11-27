package com.evaluator.analytics;

import com.evaluator.db.ResultRepository;
import com.evaluator.db.ResultRepository.MarksRow;
import com.evaluator.db.RubricRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.model.PointResult;
import com.evaluator.model.PointStatus;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.QuestionType;
import com.evaluator.model.Rubric;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Class statistics for one exam: averages, distribution, weakest questions and topics, and how
 * often the teacher agreed with the AI. Only graded sheets (ready for review or approved) count.
 */
public class AnalyticsService {

    /** Marks within this distance count as "the teacher kept the AI's marks". */
    private static final double SAME = 0.001;

    private final SheetJobRepository jobs;
    private final RubricRepository rubrics;
    private final ResultRepository results;

    public AnalyticsService(SheetJobRepository jobs, RubricRepository rubrics, ResultRepository results) {
        this.jobs = jobs;
        this.rubrics = rubrics;
        this.results = results;
    }

    public ClassStats stats(long examId) {
        Rubric rubric = rubrics.load(examId);
        double maxTotal = rubric.totalMarks();
        List<SheetJob> graded = jobs.findByExam(examId).stream()
                .filter(j -> j.status() == SheetStatus.READY_FOR_REVIEW || j.status() == SheetStatus.APPROVED)
                .toList();
        int approved = (int) graded.stream().filter(j -> j.status() == SheetStatus.APPROVED).count();

        // Per sheet: final total. Per question: sum of marks (for the averages).
        Map<String, Double> questionSums = new LinkedHashMap<>();
        rubric.questions().forEach(q -> questionSums.put(q.label(), 0.0));
        Map<String, Integer> missedCounts = new HashMap<>();
        List<Double> totals = new ArrayList<>();
        for (SheetJob job : graded) {
            double total = 0;
            for (QuestionResult r : results.findBySheet(job.id())) {
                total += r.awarded();
                questionSums.merge(r.questionLabel(), r.awarded(), Double::sum);
                for (PointResult p : r.points()) {
                    if (p.status() == PointStatus.MISSING || p.marksAwarded() <= 0) {
                        missedCounts.merge(r.questionLabel() + "\u0000" + p.pointIndex(), 1, Integer::sum);
                    }
                }
                if (r.status() == QuestionStatus.NOT_ATTEMPTED) {
                    rubric.find(r.questionLabel()).ifPresent(q -> {
                        for (int i = 0; i < q.points().size(); i++) {
                            missedCounts.merge(q.label() + "\u0000" + i, 1, Integer::sum);
                        }
                    });
                }
            }
            totals.add(total);
        }
        int n = graded.size();

        // Question averages, and the 3 weakest by percentage of their marks.
        List<ClassStats.QuestionAverage> averages = new ArrayList<>();
        for (Question q : rubric.questions()) {
            double avg = n == 0 ? 0 : questionSums.getOrDefault(q.label(), 0.0) / n;
            averages.add(new ClassStats.QuestionAverage(q.label(), avg, q.maxMarks()));
        }
        List<ClassStats.QuestionAverage> weakest = averages.stream()
                .sorted(Comparator.comparingDouble(ClassStats.QuestionAverage::percent))
                .limit(n == 0 ? 0 : 3).toList();

        // Rubric points missed most often ("weak topics").
        List<ClassStats.WeakTopic> topics = new ArrayList<>();
        missedCounts.forEach((key, count) -> {
            String[] parts = key.split("\u0000");
            rubric.find(parts[0]).ifPresent(q -> {
                int index = Integer.parseInt(parts[1]);
                if (index < q.points().size()) {
                    topics.add(new ClassStats.WeakTopic(q.label(), q.points().get(index).text(), count, n));
                }
            });
        });
        topics.sort(Comparator.comparingInt(ClassStats.WeakTopic::missedBy).reversed()
                .thenComparing(ClassStats.WeakTopic::questionLabel));

        double average = totals.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double highest = totals.stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double lowest = totals.stream().mapToDouble(Double::doubleValue).min().orElse(0);

        return new ClassStats(n, approved, maxTotal, average, highest, lowest, averages, histogram(totals, maxTotal),
                weakest, topics.stream().limit(6).toList(), agreement(examId, rubric));
    }

    /** Totals grouped into 10% bands: "0-10%", "10-20%" ... "90-100%". */
    static List<ClassStats.Bin> histogram(List<Double> totals, double maxTotal) {
        int[] counts = new int[10];
        for (double t : totals) {
            int band = maxTotal <= 0 ? 0 : (int) Math.floor(t / maxTotal * 10);
            counts[Math.max(0, Math.min(9, band))]++;   // 100% goes into the last band
        }
        List<ClassStats.Bin> bins = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            bins.add(new ClassStats.Bin((i * 10) + "-" + (i * 10 + 10) + "%", counts[i]));
        }
        return bins;
    }

    /**
     * AI vs teacher: on sheets the teacher has reviewed (approved or edited), how often the final
     * marks equal the AI's marks, the average change, and the breakdown per question type.
     */
    ClassStats.Agreement agreement(long examId, Rubric rubric) {
        Set<String> reviewedStatuses = Set.of(SheetStatus.APPROVED.name());
        Map<QuestionType, int[]> perType = new EnumMap<>(QuestionType.class);   // [questions, kept]
        Map<QuestionType, Double> changePerType = new EnumMap<>(QuestionType.class);
        int questions = 0;
        int kept = 0;
        double totalChange = 0;
        for (MarksRow row : results.marksByExam(examId)) {
            boolean reviewed = reviewedStatuses.contains(row.sheetStatus()) || row.teacherEdited();
            if (!reviewed) {
                continue;
            }
            QuestionType type = rubric.find(row.questionLabel()).map(Question::type).orElse(QuestionType.THEORY);
            double change = Math.abs(row.finalMarks() - row.aiMarks());
            boolean same = change < SAME;
            questions++;
            totalChange += change;
            if (same) {
                kept++;
            }
            int[] c = perType.computeIfAbsent(type, t -> new int[2]);
            c[0]++;
            if (same) {
                c[1]++;
            }
            changePerType.merge(type, change, Double::sum);
        }
        List<ClassStats.TypeAgreement> byType = new ArrayList<>();
        perType.forEach((type, c) -> byType.add(new ClassStats.TypeAgreement(type, c[0],
                c[0] == 0 ? 0 : 100.0 * c[1] / c[0], changePerType.getOrDefault(type, 0.0) / c[0])));
        byType.sort(Comparator.comparingDouble(ClassStats.TypeAgreement::agreementPercent));
        String mostChanged = byType.stream().filter(t -> t.agreementPercent() < 100).findFirst()
                .map(t -> t.type().name()).orElse(null);
        return new ClassStats.Agreement(questions, questions == 0 ? 0 : 100.0 * kept / questions,
                questions == 0 ? 0 : totalChange / questions, byType, mostChanged);
    }
}

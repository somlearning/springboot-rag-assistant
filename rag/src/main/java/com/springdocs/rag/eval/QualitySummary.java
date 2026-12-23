package com.springdocs.rag.eval;

import java.util.List;
import java.util.Locale;

/** Adds up the per-question results into the numbers for the README. Pure logic, no Spring, no API calls. */
public final class QualitySummary {

    /** Collects scores from 1 to 5. Null scores (judge failed, not applicable) are ignored. */
    static final class Stat {
        int n;
        int sum;
        int atLeast4;

        void add(Integer score) {
            if (score == null) {
                return;
            }
            n++;
            sum += score;
            if (score >= 4) {
                atLeast4++;
            }
        }

        double avg() {
            return n == 0 ? Double.NaN : (double) sum / n;
        }

        double rateAtLeast4() {
            return n == 0 ? Double.NaN : (double) atLeast4 / n;
        }
    }

    private final Stat ragCorrect = new Stat();
    private final Stat plainCorrect = new Stat();
    private final Stat faithful = new Stat();
    private int covered;
    private int notCovered;
    private int citeTotal;
    private int citeHits;
    private int abstainHits;
    private int unscored;

    public void add(QualityRecord r) {
        if ("not_covered".equals(r.type())) {
            notCovered++;
            if (Boolean.TRUE.equals(r.abstained())) {
                abstainHits++;
            }
            return;
        }
        covered++;
        ragCorrect.add(r.ragCorrect());
        plainCorrect.add(r.plainCorrect());
        faithful.add(r.faithful());
        if (r.citedExpected() != null) {
            citeTotal++;
            if (r.citedExpected()) {
                citeHits++;
            }
        }
        if (r.ragCorrect() == null || r.plainCorrect() == null || r.faithful() == null) {
            unscored++;
        }
    }

    public int covered() {
        return covered;
    }

    public int notCovered() {
        return notCovered;
    }

    public int unscored() {
        return unscored;
    }

    public double ragCorrectAvg() {
        return ragCorrect.avg();
    }

    public double plainCorrectAvg() {
        return plainCorrect.avg();
    }

    public double ragCorrectRate4() {
        return ragCorrect.rateAtLeast4();
    }

    public double plainCorrectRate4() {
        return plainCorrect.rateAtLeast4();
    }

    public double faithfulAvg() {
        return faithful.avg();
    }

    public double citedExpectedRate() {
        return citeTotal == 0 ? Double.NaN : (double) citeHits / citeTotal;
    }

    public double abstainRate() {
        return notCovered == 0 ? Double.NaN : (double) abstainHits / notCovered;
    }

    /** Lines for the console log at the end of a run. */
    public List<String> report(String label, String generator, String judgeModel,
                               int judgeCalls, int judgeIn, int judgeOut, double costUsd) {
        return List.of(
                "Answer-quality eval '" + label + "'  generator=" + generator + "  judge=" + judgeModel,
                "Questions: " + covered + " covered, " + notCovered + " not_covered",
                "Correctness 1-5   RAG:   avg " + num(ragCorrectAvg()) + ", scored 4+ on " + pct(ragCorrectRate4()),
                "Correctness 1-5   Plain: avg " + num(plainCorrectAvg()) + ", scored 4+ on " + pct(plainCorrectRate4()),
                "Faithfulness 1-5  RAG:   avg " + num(faithfulAvg()),
                "RAG cited an expected page: " + pct(citedExpectedRate()),
                "not_covered answered with 'the docs don't cover this': " + pct(abstainRate()) + " (" + abstainHits + " of " + notCovered + ")",
                "Not fully scored (judge failed or no reference): " + unscored,
                "Judge usage: " + judgeCalls + " calls, " + judgeIn + " in / " + judgeOut + " out tokens, est. cost $"
                        + String.format(Locale.ROOT, "%.3f", costUsd));
    }

    public static String csvHeader() {
        return "timestamp,label,generator,judge,covered,not_covered,rag_correct_avg,plain_correct_avg,"
                + "rag_correct_4plus,plain_correct_4plus,faithful_avg,cited_expected,abstain_rate,unscored,cost_usd\n";
    }

    public String csvRow(String timestamp, String label, String generator, String judgeModel, double costUsd) {
        return timestamp + "," + label + "," + generator + "," + judgeModel + "," + covered + "," + notCovered + ","
                + csv(ragCorrectAvg()) + "," + csv(plainCorrectAvg()) + ","
                + csv(ragCorrectRate4()) + "," + csv(plainCorrectRate4()) + ","
                + csv(faithfulAvg()) + "," + csv(citedExpectedRate()) + "," + csv(abstainRate()) + ","
                + unscored + "," + String.format(Locale.ROOT, "%.3f", costUsd) + "\n";
    }

    private static String num(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.2f", v);
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.0f%%", v * 100);
    }

    private static String csv(double v) {
        return Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.3f", v);
    }
}

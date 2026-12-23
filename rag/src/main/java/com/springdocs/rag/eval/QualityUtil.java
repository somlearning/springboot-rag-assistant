package com.springdocs.rag.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Small pure helpers for the answer-quality eval, kept apart so they are easy to unit test. */
final class QualityUtil {

    private QualityUtil() {
    }

    /**
     * Picks "limit" items spread evenly over the list (so a small pilot still covers every question type,
     * even when the eval set is sorted by type). limit <= 0 or >= size returns everything.
     */
    static <T> List<T> evenlySpaced(List<T> items, int limit) {
        if (limit <= 0 || limit >= items.size()) {
            return items;
        }
        List<T> picked = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            picked.add(items.get((int) ((long) i * items.size() / limit)));
        }
        return picked;
    }

    /**
     * True when an answer says the documentation does not cover the question.
     * AnswerService's system prompt tells the model to say "The documentation excerpts I found don't cover this."
     */
    static boolean looksLikeAbstention(String answer) {
        if (answer == null) {
            return false;
        }
        String t = answer.toLowerCase(Locale.ROOT).replace('\u2019', '\'');   // curly apostrophe -> straight
        return t.contains("don't cover") || t.contains("do not cover")
                || t.contains("doesn't cover") || t.contains("does not cover")
                || t.contains("not covered")
                || t.contains("don't contain") || t.contains("do not contain")
                || t.contains("doesn't contain") || t.contains("does not contain");
    }

    /** One-line, shortened text for log messages. */
    static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replace('\n', ' ').replace('\r', ' ').trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "...";
    }
}

package com.springdocs.rag.embedding;

/** Small helpers for working with embedding vectors. */
public final class VectorMath {

    private VectorMath() {
    }

    /**
     * Cosine similarity: 1.0 = same direction (same meaning), 0 = unrelated.
     * This is what pgvector's "<=>" operator computes (as a distance: 1 - similarity).
     */
    public static double cosine(float[] a, float[] b) {
        if (a.length != b.length) {
            throw new IllegalArgumentException("Dimensions differ: " + a.length + " vs " + b.length);
        }
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    /** pgvector's text format: "[0.1,0.2,...]". Lets us insert vectors with plain JDBC, no extra library. */
    public static String toPgVector(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}

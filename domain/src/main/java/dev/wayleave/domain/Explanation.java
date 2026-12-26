package dev.wayleave.domain;

import java.util.List;

/**
 * Why a question was answered with yes or no.
 *
 * @param question a set, {@code document:roadmap#view}, or a part of the rule of a permission
 * @param rule how the permission is computed; empty for everything else
 * @param path the relationships that lead to the subject or to the first of {@code because}
 * @param because the answers that this one follows from. For a yes these are the ones that were needed, for a no the ones
 *     that stood in the way.
 * @param complete false if parts were left out because the explanation would have become too long
 */
public record Explanation(
        String question,
        String rule,
        boolean allowed,
        List<Relationship> path,
        List<Explanation> because,
        boolean complete) {

    /** Answers in one explanation. The same answer can be needed in many places, so it could grow without end. */
    static final int MAX_SIZE = 200;

    static Explanation of(
            String question, String rule, boolean allowed, List<Relationship> path, List<Explanation> because) {
        int size = 1;
        for (Explanation one : because) {
            size += one.size();
        }
        boolean fits = size <= MAX_SIZE;
        return new Explanation(
                question,
                rule,
                allowed,
                List.copyOf(path),
                fits ? List.copyOf(because) : List.of(),
                fits && because.stream().allMatch(Explanation::complete));
    }

    /** The same reasons for another question. */
    Explanation answering(String other, String otherRule, List<Relationship> otherPath) {
        return new Explanation(other, otherRule, allowed, List.copyOf(otherPath), because, complete);
    }

    /** Roughly the bytes that it takes in memory. Rules and paths can be much longer than the rest. */
    public int weight() {
        int weight = 200 + 2 * (question.length() + rule.length());
        for (Relationship one : path) {
            weight += 400 + 2 * one.toString().length();
        }
        for (Explanation one : because) {
            weight += one.weight();
        }
        return weight;
    }

    /** At most {@link #MAX_SIZE}, so counting is cheap. */
    private int size() {
        int size = 1;
        for (Explanation one : because) {
            size += one.size();
        }
        return size;
    }
}

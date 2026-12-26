package dev.wayleave.domain;

import java.util.List;
import java.util.stream.Collectors;

/** How a permission follows from relations and other permissions. */
public sealed interface Expression {

    /** Everybody who has this relation or permission to the same object. */
    record Name(String name) implements Expression {
        @Override
        public String toString() {
            return name;
        }
    }

    /** Everybody who has the relation or permission {@code target} to an object that {@code relation} names. */
    record Arrow(String relation, String target) implements Expression {
        @Override
        public String toString() {
            return relation + "->" + target;
        }
    }

    /** Everybody in at least one of the parts. */
    record Union(List<Expression> parts) implements Expression {
        @Override
        public String toString() {
            return join(parts, " + ");
        }
    }

    /** Everybody in all of the parts. */
    record Intersection(List<Expression> parts) implements Expression {
        @Override
        public String toString() {
            return join(parts, " & ");
        }
    }

    /** Everybody in the base and in none of the excluded parts. */
    record Exclusion(Expression base, List<Expression> excluded) implements Expression {
        @Override
        public String toString() {
            return inner(base) + " - " + join(excluded, " - ");
        }
    }

    private static String join(List<Expression> parts, String operator) {
        return parts.stream().map(Expression::inner).collect(Collectors.joining(operator));
    }

    private static String inner(Expression part) {
        return part instanceof Name || part instanceof Arrow ? part.toString() : "(" + part + ")";
    }
}

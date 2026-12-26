package dev.wayleave.domain;

import dev.wayleave.domain.Expression.Arrow;
import dev.wayleave.domain.Expression.Exclusion;
import dev.wayleave.domain.Expression.Intersection;
import dev.wayleave.domain.Expression.Name;
import dev.wayleave.domain.Expression.Union;
import dev.wayleave.domain.Schema.Accepted;
import dev.wayleave.domain.Schema.Member;
import dev.wayleave.domain.Schema.Permission;
import dev.wayleave.domain.Schema.Relation;
import dev.wayleave.domain.SchemaException.Problem;
import dev.wayleave.domain.SchemaRules.Place;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reads the schema language.
 *
 * <pre>
 * schema     = { type }
 * type       = "type" name "{" { relation | permission } "}"
 * relation   = "relation" name ":" accepted { "|" accepted }
 * accepted   = name [ "#" name ]
 * permission = "permission" name "=" expression
 * expression = part { "+" part } | part { "&" part } | part { "-" part }
 * part       = name [ "->" name ] | "(" expression ")"
 * </pre>
 *
 * Different operators next to each other need parentheses, so nobody has to know which one comes first.
 *
 * A comment starts with {@code //} and ends with the line.
 */
public final class SchemaParser {

    public static final int MAX_LENGTH = 64 * 1024;
    static final int MAX_TYPES = 200;
    static final int MAX_MEMBERS = 100;
    static final int MAX_NESTING = 20;
    static final int MAX_PARTS = 100;
    static final int MAX_PROBLEMS = 100;

    private static final Set<String> OPERATORS = Set.of("+", "&", "-");

    private record Token(String text, int line, int column) {
        boolean isName() {
            return !text.isEmpty() && Character.isLetter(text.charAt(0));
        }
    }

    private final List<Token> tokens;
    private final Map<String, Map<String, Member>> types = new LinkedHashMap<>();
    /** Where each member is defined, for problems that show only later. */
    private final Map<Place, Token> defined = new HashMap<>();

    private final List<Problem> problems = new ArrayList<>();
    private int next;
    /** Names in the permission that is being read. */
    private int parts;

    private SchemaParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    /**
     * Reads and validates a schema.
     *
     * @throws SchemaException with the first syntax error, or with everything that the validation found
     */
    public static Schema parse(String text) {
        if (text.length() > MAX_LENGTH) {
            throw new SchemaException(
                    List.of(new Problem(1, 1, "A schema has at most %d characters.".formatted(MAX_LENGTH))));
        }
        if (text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
            throw new SchemaException(List.of(new Problem(1, 1, "A schema is plain text without control characters.")));
        }
        return new SchemaParser(tokens(text)).schema();
    }

    private Schema schema() {
        while (!peek().text().isEmpty()) {
            type();
        }
        Set<Place> excluding = SchemaRules.check(types, (place, message) -> problem(defined.get(place), message));
        if (types.size() > MAX_TYPES) {
            problems.add(new Problem(1, 1, "A schema has at most %d types.".formatted(MAX_TYPES)));
        }
        if (!problems.isEmpty()) {
            throw new SchemaException(problems);
        }
        return new Schema(types, excluding);
    }

    private void type() {
        expect("type");
        Token name = name("type");
        Map<String, Member> members = new LinkedHashMap<>();
        if (types.putIfAbsent(name.text(), members) != null) {
            problem(name, "The type %s is defined twice.".formatted(name.text()));
        }
        expect("{");
        while (!skip("}")) {
            Token member;
            Member definition;
            if (skip("relation")) {
                member = name("relation");
                expect(":");
                definition = relation();
            } else if (skip("permission")) {
                member = name("permission");
                expect("=");
                parts = 0;
                definition = new Permission(expression(0));
                if (parts > MAX_PARTS) {
                    problem(member, "A permission has at most %d parts.".formatted(MAX_PARTS));
                }
            } else {
                throw syntax(peek(), "Expected \"relation\", \"permission\" or \"}\"");
            }
            if (members.putIfAbsent(member.text(), definition) == null) {
                defined.putIfAbsent(new Place(name.text(), member.text()), member);
            } else {
                problem(member, "%s is defined twice.".formatted(member.text()));
            }
        }
        if (members.size() > MAX_MEMBERS) {
            problem(name, "A type has at most %d relations and permissions.".formatted(MAX_MEMBERS));
        }
    }

    private Relation relation() {
        List<Accepted> accepted = new ArrayList<>();
        do {
            String type = name("type").text();
            accepted.add(
                    new Accepted(type, skip("#") ? Optional.of(name("relation").text()) : Optional.empty()));
        } while (skip("|"));
        return new Relation(accepted.stream().distinct().toList());
    }

    private Expression expression(int nesting) {
        if (nesting > MAX_NESTING) {
            throw new SchemaException(List.of(new Problem(
                    peek().line(), peek().column(), "At most %d nested parentheses.".formatted(MAX_NESTING))));
        }
        Expression first = part(nesting);
        String operator = peek().text();
        if (!OPERATORS.contains(operator)) {
            return first;
        }
        List<Expression> others = new ArrayList<>();
        while (skip(operator)) {
            others.add(part(nesting));
        }
        if (OPERATORS.contains(peek().text())) {
            throw new SchemaException(List.of(new Problem(
                    peek().line(),
                    peek().column(),
                    "Put parentheses around one of the parts: %s and %s are next to each other."
                            .formatted(operator, peek().text()))));
        }
        if (operator.equals("-")) {
            return new Exclusion(first, List.copyOf(others));
        }
        others.addFirst(first);
        return operator.equals("+") ? new Union(List.copyOf(others)) : new Intersection(List.copyOf(others));
    }

    private Expression part(int nesting) {
        if (skip("(")) {
            Expression inner = expression(nesting + 1);
            expect(")");
            return inner;
        }
        parts++;
        String name = name("relation or permission").text();
        return skip("->") ? new Arrow(name, name("relation or permission").text()) : new Name(name);
    }

    private Token name(String what) {
        Token token = peek();
        if (!token.isName()) {
            throw syntax(token, "Expected the name of a %s".formatted(what));
        }
        try {
            Names.name(token.text(), "name of a " + what);
        } catch (IllegalArgumentException e) {
            throw new SchemaException(List.of(new Problem(token.line(), token.column(), e.getMessage())));
        }
        next++;
        return token;
    }

    private void expect(String text) {
        if (!skip(text)) {
            throw syntax(peek(), "Expected \"%s\"".formatted(text));
        }
    }

    private boolean skip(String text) {
        boolean found = peek().text().equals(text);
        if (found) {
            next++;
        }
        return found;
    }

    /** The next token. The last one is empty and stands for the end. */
    private Token peek() {
        return tokens.get(next);
    }

    private void problem(Token at, String message) {
        if (problems.size() < MAX_PROBLEMS) {
            problems.add(new Problem(at.line(), at.column(), message));
        }
    }

    private static SchemaException syntax(Token at, String expected) {
        String found = at.text().isEmpty() ? "the end of the text" : "\"" + at.text() + "\"";
        return new SchemaException(
                List.of(new Problem(at.line(), at.column(), "%s, found %s.".formatted(expected, found))));
    }

    private static List<Token> tokens(String text) {
        List<Token> tokens = new ArrayList<>();
        int line = 1;
        int lineStart = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            int start = i;
            if (isLineEnd(c)) {
                // A line ends with LF, CR or both.
                i += text.startsWith("\r\n", i) ? 2 : 1;
                line++;
                lineStart = i;
            } else if (c == ' ' || c == '\t') {
                i++;
            } else if (text.startsWith("//", i)) {
                while (i < text.length() && !isLineEnd(text.charAt(i))) {
                    i++;
                }
            } else {
                boolean word = isWord(c);
                if (text.startsWith("->", i)) {
                    i++;
                }
                do {
                    i++;
                } while (word && i < text.length() && isWord(text.charAt(i)));
                tokens.add(new Token(text.substring(start, i), line, start - lineStart + 1));
            }
        }
        tokens.add(new Token("", line, i - lineStart + 1));
        return tokens;
    }

    private static boolean isLineEnd(char c) {
        return c == '\n' || c == '\r';
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}

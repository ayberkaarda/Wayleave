package dev.wayleave.domain;

import dev.wayleave.domain.Schema.Accepted;
import dev.wayleave.domain.SchemaException.Problem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the schema language.
 *
 * <pre>
 * schema   = { type }
 * type     = "type" name "{" { relation } "}"
 * relation = "relation" name ":" accepted { "|" accepted }
 * accepted = name [ "#" name ]
 * </pre>
 *
 * A comment starts with {@code //} and ends with the line.
 */
public final class SchemaParser {

    public static final int MAX_LENGTH = 64 * 1024;
    static final int MAX_TYPES = 200;
    static final int MAX_RELATIONS = 100;

    private record Token(String text, int line, int column) {
        boolean isName() {
            return !text.isEmpty() && Character.isLetter(text.charAt(0));
        }
    }

    /** A reference to check once all types are known. */
    private record Reference(Accepted accepted, Token at) {}

    private final List<Token> tokens;
    private final Map<String, Map<String, List<Accepted>>> types = new LinkedHashMap<>();
    private final List<Reference> references = new ArrayList<>();
    private final List<Problem> problems = new ArrayList<>();
    private int next;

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
        for (Reference reference : references) {
            Accepted accepted = reference.accepted();
            Map<String, List<Accepted>> relations = types.get(accepted.type());
            if (relations == null) {
                problem(reference.at(), "There is no type %s.".formatted(accepted.type()));
            } else if (accepted.relation().isPresent()
                    && !relations.containsKey(accepted.relation().get())) {
                problem(
                        reference.at(),
                        "The type %s has no relation %s."
                                .formatted(accepted.type(), accepted.relation().get()));
            }
        }
        if (types.size() > MAX_TYPES) {
            problems.add(new Problem(1, 1, "A schema has at most %d types.".formatted(MAX_TYPES)));
        }
        if (!problems.isEmpty()) {
            throw new SchemaException(problems);
        }
        return new Schema(types);
    }

    private void type() {
        expect("type");
        Token name = name("type");
        Map<String, List<Accepted>> relations = new LinkedHashMap<>();
        if (types.putIfAbsent(name.text(), relations) != null) {
            problem(name, "The type %s is defined twice.".formatted(name.text()));
        }
        expect("{");
        while (!peek().text().equals("}")) {
            expect("relation");
            Token relation = name("relation");
            expect(":");
            List<Accepted> accepted = new ArrayList<>();
            do {
                accepted.add(accepted());
            } while (skip("|"));
            if (relations.putIfAbsent(relation.text(), List.copyOf(accepted)) != null) {
                problem(relation, "The relation %s is defined twice.".formatted(relation.text()));
            }
        }
        expect("}");
        if (relations.size() > MAX_RELATIONS) {
            problem(name, "A type has at most %d relations.".formatted(MAX_RELATIONS));
        }
    }

    private Accepted accepted() {
        Token type = name("type");
        Optional<String> relation = skip("#") ? Optional.of(name("relation").text()) : Optional.empty();
        Accepted accepted = new Accepted(type.text(), relation);
        references.add(new Reference(accepted, type));
        return accepted;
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
        problems.add(new Problem(at.line(), at.column(), message));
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

package dev.codeatlas.engine.model;

/**
 * Where a relationship was observed.
 *
 * @param origin what syntax produced it: {@code import}, {@code extends}, {@code implements},
 *               {@code field-type}, {@code param-type}, {@code return-type}, {@code local-var-type},
 *               {@code generic-arg}, {@code throws}, {@code cast}, {@code instanceof}, {@code class-literal},
 *               {@code method-call}, {@code object-creation}, {@code constructor-call}, {@code method-reference},
 *               {@code static-access}, {@code type-reference}
 */
public record Evidence(String filePath, int line, String origin) implements Comparable<Evidence> {

    @Override
    public int compareTo(Evidence o) {
        int c = filePath.compareTo(o.filePath);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(line, o.line);
        return c != 0 ? c : origin.compareTo(o.origin);
    }
}

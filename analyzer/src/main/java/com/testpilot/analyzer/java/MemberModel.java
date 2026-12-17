package com.testpilot.analyzer.java;

import java.util.Set;

/**
 * One member of a class, normalised so that comments and formatting do not count as changes.
 *
 * @param key         unique within its top-level type, e.g. {@code deposit(double)},
 *                    {@code <init>(long)}, {@code balance}, {@code Inner.run()}
 * @param declaration the member without its body (modifiers, annotations, types, initialiser)
 * @param body        the body (empty for fields and abstract methods)
 * @param runsAtInit  true for fields with an initial value and for initializer blocks: these run
 *                    in source order when the class or object is created, so their order matters
 */
public record MemberModel(
    Kind kind,
    String key,
    String name,
    String declaration,
    String body,
    Set<String> annotations,
    boolean runsAtInit,
    int beginLine,
    int endLine) {

    public enum Kind { METHOD, CONSTRUCTOR, FIELD, ENUM_CONSTANT, INITIALIZER, NESTED_TYPE }
}

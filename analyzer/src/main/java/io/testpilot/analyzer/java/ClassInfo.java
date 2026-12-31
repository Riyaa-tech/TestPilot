package io.testpilot.analyzer.java;

import java.util.List;
import java.util.Set;

/**
 * One top-level Java class (or interface, enum, record) of the project.
 *
 * @param references project classes this class uses (fields, parameters, {@code new}, static calls, imports)
 * @param calledMethods names of the methods this class calls, e.g. {@code calculateTotal}
 */
public record ClassInfo(String name, String simpleName, String path, boolean test, int beginLine, int endLine,
                        List<MethodRange> methods, Set<String> references, Set<String> calledMethods) {

    /** A method or constructor and its lines; {@code <init>} for constructors. */
    public record MethodRange(String name, int beginLine, int endLine) {
    }

    public String methodAt(int line) {
        for (MethodRange m : methods) {
            if (line >= m.beginLine() && line <= m.endLine()) {
                return m.name();
            }
        }
        return null;
    }
}

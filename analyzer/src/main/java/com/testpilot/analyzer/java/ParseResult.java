package com.testpilot.analyzer.java;

/** Either a parsed file model, or the reason the file could not be parsed. */
public record ParseResult(String path, JavaFileModel model, String problem) {

    public static ParseResult ok(JavaFileModel model) {
        return new ParseResult(model.path(), model, null);
    }

    public static ParseResult failed(String path, String problem) {
        return new ParseResult(path, null, problem);
    }

    public boolean isOk() {
        return model != null;
    }
}

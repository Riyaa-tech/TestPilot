package com.testpilot.analyzer.java;

import java.util.List;

/** The parsed, normalised content of one Java source file. */
public record JavaFileModel(
    String path,
    SourceSet sourceSet,
    String packageName,
    List<ImportModel> imports,
    List<TypeModel> types,
    TestFramework testFramework) {

    public record ImportModel(String name, boolean isStatic, boolean isAsterisk) {
    }

    public enum TestFramework { JUNIT5, JUNIT4, JUNIT3, TESTNG, NONE }
}

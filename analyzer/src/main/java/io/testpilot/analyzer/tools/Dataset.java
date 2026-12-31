package io.testpilot.analyzer.tools;

import io.testpilot.analyzer.UpdateRecord;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/** Reads the labelled dataset: datasets/data/*.jsonl.gz, one update per line. */
final class Dataset {

    static final ObjectMapper JSON = JsonMapper.builder().build();

    record Row(String id, String project, String domain, String changeType, UpdateRecord record,
               boolean compiled, boolean fullSuiteRequired, Set<String> affected, Set<String> allTests) {
    }

    private Dataset() {
    }

    static List<Row> read(Path dir) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".jsonl.gz")).sorted().toList();
        }
        List<Row> rows = new ArrayList<>();
        for (Path f : files) {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    JsonNode n = JSON.readTree(line);
                    JsonNode truth = n.path("groundTruth");
                    rows.add(new Row(n.get("id").asString(), n.get("project").asString(), n.get("domain").asString(),
                            n.get("changeType").asString(), JSON.treeToValue(n.get("record"), UpdateRecord.class),
                            truth.path("compiled").asBoolean(false), truth.path("fullSuiteRequired").asBoolean(false),
                            strings(truth.path("affectedTests")), strings(truth.path("allTests"))));
                }
            }
        }
        return rows;
    }

    private static Set<String> strings(JsonNode array) {
        Set<String> out = new TreeSet<>();
        array.forEach(v -> out.add(v.asString()));
        return out;
    }
}

import pandas as pd

from testpilot_research.sources import tcpci


def test_class_name_from_paths():
    assert tcpci.class_name("core/src/test/java/org/a/BTest.java") == ("core", "org.a.BTest")
    assert tcpci.class_name("src/test/java/org/a/BTest.java") == ("", "org.a.BTest")
    path = "api/src/integrationTest/java/org/a/ApiIT.java"
    assert tcpci.class_name(path) == ("api", "org.a.ApiIT")
    assert tcpci.class_name("legacy/java/org/a/OldTest.java") == ("legacy", "org.a.OldTest")


def test_colliding_class_names_keep_module_prefix():
    id_map = pd.DataFrame({"key": ["a/src/test/java/x/T.java", "b/src/test/java/x/T.java",
                                   "a/src/test/java/x/U.java"], "value": [1, 2, 3]})
    names = tcpci.test_names(id_map, pd.Series([1, 2, 3]))
    assert names == {1: "a:x.T", 2: "b:x.T", 3: "x.U"}


def _write_project(folder):
    folder.mkdir()
    (folder / "builds.csv").write_text(
        "id,commits,started_at\n"
        "10,aaaa,2020-01-01 10:00:00+00:00\n"
        "11,bbbb#cccc,2020-01-02 10:00:00+00:00\n")
    (folder / "exe.csv").write_text(
        "test,build,job,verdict,duration\n"
        "1,10,100,0,1500\n"
        "1,11,110,2,2000\n"
        "2,11,110,1,10\n")
    (folder / "id_map.csv").write_text(
        "key,value\nsrc/test/java/p/ATest.java,1\nsrc/test/java/p/BTest.java,2\n")


def test_load_project_converts_to_schema(tmp_path):
    _write_project(tmp_path / "owner@repo")
    runs = tcpci.load_project(tmp_path / "owner@repo")

    assert list(runs["project"].unique()) == ["owner/repo"]
    assert list(runs["outcome"]) == ["passed", "failed", "failed"]  # verdicts 0, 2, 1
    assert list(runs["duration_s"]) == [1.5, 2.0, 0.01]           # milliseconds -> seconds
    assert runs.loc[0, "commit_sha"] == "aaaa"                     # single-commit build
    assert pd.isna(runs.loc[1, "commit_sha"])                      # ambiguous multi-commit build
    assert set(runs["label_source"]) == {"real_ci"}

    summary = tcpci.summarize(runs)
    assert summary.loc["owner/repo", "builds_with_failure"] == 1
    assert summary.loc["owner/repo", "builds_with_known_commit"] == 1

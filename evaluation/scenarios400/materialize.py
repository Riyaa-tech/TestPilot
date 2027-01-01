#!/usr/bin/env python3
"""Turns the 400 supplied scenarios into real git commits in 8 isolated local fixture repositories.

The supplied scenarios describe each change with file paths, an operation name and a GitHub push
event whose commit ids are placeholders. They contain no code. TestPilot analyses real git output
and real Java sources, so every scenario has to become a real commit first. This script does that
with FIXED RULES PER OPERATION (below), written and committed before TestPilot saw any scenario.
It never looks at TestPilot's output.

Rules that keep it faithful to the input:
- Scenarios are processed in sequence order per repository; history accumulates in one git repo.
- The files a scenario commit touches are exactly its `changed_files`, with the action the push
  event gives (added / modified / removed). Nothing else changes in a scenario commit.
- Adapter ("prep") commits: when a scenario modifies a file that doesn't exist yet, or needs a call
  site to exist (e.g. a rename needs someone calling the renamed method), a separate prep commit
  creates it BEFORE the scenario commit. Prep commits are not scenarios: they are not sent to
  TestPilot and not scored. After a scenario that removes files (delete_class_or_method), a prep
  commit restores them before the next scenario, because later scenarios modify them again.
  Every prep commit is listed in manifest.json with its reason.
- No remote is configured: nothing can be pushed anywhere, least of all to the upstream repositories.

Fixture architecture (plain Java 21 + JUnit 5, no Spring: see README for what that means):
  <base>/<module>/<X>Service   create(name, amount) -> DomainRecord via DomainRecordMapper,
                               total(a, b), label(id) [called by ModuleFacade], handle(request)
                               [called by ModuleController]; test <X>ServiceTest
  <base>/<module>/<X>Controller, <X>Repository (added by add_new_module; use the service and DomainEntity)
  common/DomainRecord, DomainRecordMapper (+ DomainRecordMapperTest)  shared model used by every service
  common/SharedPolicy (+ SharedPolicyTest, under src/main/java exactly as the dataset lists it)
  common/ModuleFacade  calls label() of services;  api/ModuleController calls handle() (+ ModuleControllerTest)
  config/DependencyAdapter, persistence/DomainEntity (+ DomainRepositoryTest),
  security/SecurityConfiguration -> TokenService (+ SecurityConfigurationTest),
  src/main/resources/application.yml (+ config/ApplicationConfigurationTest), db/migration/*.sql

    python3 evaluation/scenarios400/materialize.py [--out DIR]
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
from collections import OrderedDict, defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
INPUT = HERE / "input" / "testpilot_400_scenarios.jsonl"
AUTHOR = ("TestPilot Evaluation", "evaluation@example.invalid")

SPECIAL = {"Application", "ModuleFacade", "SharedPolicy", "SharedPolicyTest", "DomainRecord",
           "DomainRecordMapper", "ModuleController", "DependencyAdapter", "DomainEntity",
           "SecurityConfiguration", "TokenService"}
TEST_OF = {  # canonical tests of the special classes (paths relative to the base package)
    "DomainRecordMapper": "common/DomainRecordMapperTest", "DomainRecord": "common/DomainRecordMapperTest",
    "ModuleController": "api/ModuleControllerTest", "DomainEntity": "persistence/DomainRepositoryTest",
    "SecurityConfiguration": "security/SecurityConfigurationTest", "TokenService": "security/SecurityConfigurationTest",
    "Application": "ApplicationSmokeTest",
}


# ----------------------------------------------------------------------------- Java source model


class JavaClass:
    """A Java file as package + imports + class header + ordered members (key -> source text)."""

    def __init__(self, pkg: str, name: str, header: str, doc: str = ""):
        self.pkg, self.name, self.header, self.doc = pkg, name, header, doc
        self.imports: set[str] = set()
        self.members: OrderedDict[str, str] = OrderedDict()
        self.comments: list[str] = []

    def render(self) -> str:
        out = [f"package {self.pkg};", ""]
        if self.imports:
            out += sorted(f"import {i};" for i in self.imports)
            out.append("")
        if self.doc:
            out.append(f"/** {self.doc} */")
        out.append(self.header + " {")
        out.append("")
        for text in self.members.values():
            out.append(text.rstrip())
            out.append("")
        out += [f"    // {c}" for c in self.comments]
        if out[-1] == "":
            out.pop()
        out.append("}")
        return "\n".join(out) + "\n"


def method(body: str) -> str:
    """Indents a member written without leading indentation."""
    return "\n".join(("    " + line) if line else "" for line in body.strip("\n").splitlines())


# ----------------------------------------------------------------------------- one fixture project


class Fixture:
    def __init__(self, repo: Path, scenarios: list[dict]):
        self.repo = repo
        self.rows = scenarios
        first = next(f for s in scenarios for f in s["changed_files"] if f.startswith("src/main/java/"))
        self.base_path = "/".join(first.split("/")[3:6])          # com/example/ecommerce
        self.base = self.base_path.replace("/", ".")
        self.project = scenarios[0]["source_repository"].split("/")[1]
        self.domain = scenarios[0]["domain"]
        self.classes: dict[str, JavaClass] = {}                    # path -> model (kept after removal)
        self.text: dict[str, str] = {}                             # non-Java files
        self.present: set[str] = set()                             # paths that exist in the tree
        self.removed_last: list[str] = []
        self.pom_revision = 0
        self.pom_dependency = False
        self.handle_variant: dict[str, int] = defaultdict(int)
        self.label_name: dict[str, str] = {}
        self.guards: dict[str, list[int]] = {}
        self.amount_expr: dict[str, str] = {}
        self.mapper_attrs: list[int] = []
        self.config_revisions: list[int] = []
        self.security_roles: list[str] = []
        self.manifest: list[dict] = []

    # -- paths

    def jpath(self, rel: str, test: bool = False) -> str:
        return f"src/{'test' if test else 'main'}/java/{self.base_path}/{rel}.java"

    @staticmethod
    def cls_name(path: str) -> str:
        return path.rsplit("/", 1)[-1].removesuffix(".java")

    def pkg_of(self, path: str) -> str:
        return path.split("/java/", 1)[1].rsplit("/", 1)[0].replace("/", ".")

    def fqcn(self, path: str) -> str:
        return self.pkg_of(path) + "." + self.cls_name(path)

    def role(self, path: str) -> str:
        if path == "pom.xml":
            return "pom"
        if path.endswith(".md"):
            return "doc"
        if path.endswith("application.yml"):
            return "config"
        if "/db/migration/" in path:
            return "migration"
        name = self.cls_name(path)
        if path.startswith("src/test/java/"):
            return "test"
        if name in SPECIAL:
            return name
        if name.endswith("Controller"):
            return "controller"
        if name.endswith("Repository"):
            return "repository"
        return "service"   # every other main class has the service shape (XService, XRepositoryAdapter, ...)

    def test_path_for(self, main_path: str) -> str | None:
        name = self.cls_name(main_path)
        if name in TEST_OF:
            return self.jpath(TEST_OF[name], test=True)
        if self.role(main_path) == "service":
            return main_path.replace("src/main/java/", "src/test/java/").replace(".java", "Test.java")
        return None

    def subject_of(self, test_path: str) -> str:
        name = self.cls_name(test_path)
        special = {v.split("/")[-1]: k for k, v in TEST_OF.items()}
        if name == "DomainRecordMapperTest":
            return self.jpath("common/DomainRecordMapper")
        if name == "ApplicationConfigurationTest":
            return "src/main/resources/application.yml"
        if name in special:
            return self.jpath(TEST_OF_SUBJECT[name])
        return test_path.replace("src/test/java/", "src/main/java/").removesuffix("Test.java") + ".java"

    # -- writing

    def put(self, path: str, model: JavaClass | None = None, text: str | None = None) -> None:
        if model is not None:
            self.classes[path] = model
        if text is not None:
            self.text[path] = text
        self.present.add(path)
        target = self.repo / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(self.classes[path].render() if path in self.classes else self.text[path])

    def write(self, path: str) -> None:
        self.put(path)

    def remove(self, path: str) -> None:
        (self.repo / path).unlink(missing_ok=True)
        self.present.discard(path)

    def git(self, *args: str, env: dict | None = None) -> str:
        return subprocess.run(["git", "-C", str(self.repo), *args], check=True, capture_output=True, text=True,
                              env=env).stdout.strip()

    def commit(self, message: str, when: str) -> str | None:
        self.git("add", "-A")
        if not self.git("status", "--porcelain"):
            return None
        import os
        env = {**os.environ, "GIT_AUTHOR_NAME": AUTHOR[0], "GIT_AUTHOR_EMAIL": AUTHOR[1],
               "GIT_COMMITTER_NAME": AUTHOR[0], "GIT_COMMITTER_EMAIL": AUTHOR[1],
               "GIT_AUTHOR_DATE": when, "GIT_COMMITTER_DATE": when}
        self.git("commit", "-q", "-m", message, env=env)
        return self.git("rev-parse", "HEAD")

    # -- baselines

    def ensure(self, path: str, reasons: list[str], why: str) -> None:
        """Creates a file (and what it needs) if it doesn't exist yet."""
        if path in self.present:
            return
        if path in self.classes or path in self.text:     # removed earlier: bring it back unchanged
            self.write(path)
            reasons.append(f"restore {path} ({why})")
            return
        self.create(path, reasons, why)

    def create(self, path: str, reasons: list[str], why: str) -> None:
        role = self.role(path)
        if role in ("service", "controller", "repository", "DomainRecordMapper"):
            self.ensure(self.jpath("common/DomainRecord"), reasons, "shared model used by services")
        if role in ("service", "controller", "repository"):
            self.ensure(self.jpath("common/DomainRecordMapper"), reasons, "shared model used by services")
        if role in ("repository", "controller"):
            self.ensure(self.jpath("persistence/DomainEntity"), reasons, "entity used by repositories")
        builder = {
            "service": self.new_service, "controller": self.new_controller, "repository": self.new_repository,
            "Application": self.new_application, "ModuleFacade": self.new_facade, "SharedPolicy": self.new_policy,
            "SharedPolicyTest": self.new_policy_check, "DomainRecord": self.new_record,
            "DomainRecordMapper": self.new_mapper, "ModuleController": self.new_module_controller,
            "DependencyAdapter": self.new_adapter, "DomainEntity": self.new_entity,
            "SecurityConfiguration": self.new_security, "TokenService": self.new_token,
            "config": self.new_config, "migration": self.new_migration, "doc": self.new_doc, "pom": self.new_pom,
            "test": self.new_test,
        }[role]
        if role == "SecurityConfiguration":
            self.ensure(self.jpath("security/TokenService"), reasons, "used by SecurityConfiguration")
        builder(path)
        reasons.append(f"create {path} ({why})")
        test = self.test_path_for(path) if role != "test" else None
        if test and test not in self.present:
            self.ensure(test, reasons, f"test of {self.cls_name(path)}")

    # -- class builders (baseline versions)

    def service_module(self, path: str) -> str:
        return self.pkg_of(path).rsplit(".", 1)[-1]

    def new_service(self, path: str) -> None:
        name, pkg = self.cls_name(path), self.pkg_of(path)
        c = JavaClass(pkg, name, f"public class {name}", f"{name}: part of the {self.service_module(path)} module.")
        c.imports |= {f"{self.base}.common.DomainRecord", f"{self.base}.common.DomainRecordMapper"}
        m = self.service_module(path)
        c.members["mapper"] = method("private final DomainRecordMapper mapper = new DomainRecordMapper();")
        c.members["create"] = method(f"""
public DomainRecord create(String name, long amount) {{
    if (name == null || name.isBlank()) {{
        throw new IllegalArgumentException("name is required");
    }}
    return mapper.toRecord("{m}", name, amount);
}}""")
        c.members["total"] = method("""
public long total(long a, long b) {
    return a + b;
}""")
        c.members["label"] = method(f"""
public String label(String id) {{
    return "{m}:" + id;
}}""")
        c.members["handle"] = method(f"""
public String handle(String request) {{
    return "{m} handled " + request;
}}""")
        self.label_name[path] = "label"
        self.guards[path] = []
        self.amount_expr[path] = "amount"
        self.put(path, c)

    def render_create(self, path: str) -> None:
        """create() from the service's accumulated state: every guard a bug fix added stays."""
        c = self.classes[path]
        m = self.service_module(path)
        guards = "".join(f"""
    if (name.length() > {limit}) {{
        throw new IllegalArgumentException("name is too long");
    }}""" for limit in self.guards[path])
        c.members["create"] = method(f"""
public DomainRecord create(String name, long amount) {{
    if (name == null || name.isBlank()) {{
        throw new IllegalArgumentException("name is required");
    }}{guards}
    return mapper.toRecord("{m}", name, {self.amount_expr[path]});
}}""")

    def new_test_class(self, path: str, subject_path: str | None, field: str | None) -> JavaClass:
        name, pkg = self.cls_name(path), self.pkg_of(path)
        c = JavaClass(pkg, name, f"class {name}")
        c.imports |= {"org.junit.jupiter.api.Test", "static org.junit.jupiter.api.Assertions.*"}
        if subject_path and subject_path.endswith(".java"):
            if self.pkg_of(subject_path) != pkg:
                c.imports.add(self.fqcn(subject_path))
            if field:
                s = self.cls_name(subject_path)
                c.members["subject"] = method(f"private final {s} {field} = new {s}();")
        return c

    def new_test(self, path: str) -> None:
        name = self.cls_name(path)
        base_name = name.removesuffix("Test")
        if name == "ApplicationSmokeTest":
            c = self.new_test_class(path, self.jpath("Application"), None)
            c.members["starts"] = method(f"""
@Test
void applicationHasAName() {{
    assertEquals("{self.project}", Application.name());
}}""")
        elif name == "ApplicationConfigurationTest":
            c = self.new_test_class(path, None, None)
            c.imports |= {"java.io.InputStream", "java.nio.charset.StandardCharsets"}
            c.members["read"] = method("""
private String config() throws Exception {
    try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
        return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
}""")
            c.members["present"] = method("""
@Test
void applicationYmlNamesTheFixture() throws Exception {
    assertTrue(config().contains("fixture:"));
}""")
        elif name == "DomainRecordMapperTest":
            c = self.new_test_class(path, self.jpath("common/DomainRecordMapper"), "mapper")
            c.members["maps"] = method("""
@Test
void mapsFields() {
    DomainRecord r = mapper.toRecord("m", "alpha", 10);
    assertEquals("m", r.module());
    assertEquals("alpha", r.name());
    assertEquals(10, r.amount());
}""")
        elif name == "ModuleControllerTest":
            c = self.new_test_class(path, self.jpath("api/ModuleController"), "controller")
            c.members["exists"] = method("""
@Test
void controllerStarts() {
    assertNotNull(controller.routes());
}""")
        elif name == "DomainRepositoryTest":
            c = self.new_test_class(path, self.jpath("persistence/DomainEntity"), None)
            c.members["entity"] = method("""
@Test
void entityKeepsItsName() {
    DomainEntity e = new DomainEntity(1L, "alpha");
    assertEquals("alpha", e.name());
}""")
        elif name == "SecurityConfigurationTest":
            c = self.new_test_class(path, self.jpath("security/SecurityConfiguration"), "security")
            c.members["roles"] = method("""
@Test
void permitsKnownRoles() {
    assertTrue(security.permits("ADMIN"));
    assertFalse(security.permits("GUEST"));
}""")
            c.members["token"] = method("""
@Test
void issuesTokens() {
    assertTrue(security.issueFor("ana").contains("ana"));
}""")
        else:   # test of a service-shaped class
            subject = path.replace("src/test/java/", "src/main/java/").removesuffix("Test.java") + ".java"
            c = self.new_test_class(path, subject, "service")
            c.imports.add(f"{self.base}.common.DomainRecord")
            c.members["create"] = method("""
@Test
void createsARecord() {
    DomainRecord r = service.create("alpha", 10);
    assertEquals("alpha", r.name());
    assertEquals(10, r.amount());
}""")
            c.members["total"] = method("""
@Test
void addsTotals() {
    assertEquals(5, service.total(2, 3));
}""")
            label = self.label_name.get(subject, "label")
            c.members["label"] = method(f"""
@Test
void labelsIds() {{
    assertTrue(service.{label}("7").endsWith("7"));
}}""")
            del base_name
        self.put(path, c)

    def new_controller(self, path: str) -> None:
        name, pkg = self.cls_name(path), self.pkg_of(path)
        service = name.removesuffix("Controller") + "Service"
        repo = name.removesuffix("Controller") + "Repository"
        c = JavaClass(pkg, name, f"public class {name}", f"HTTP-facing entry point of the {pkg.rsplit('.', 1)[-1]} module.")
        c.members["service"] = method(f"private final {service} service = new {service}();")
        c.members["repository"] = method(f"private final {repo} repository = new {repo}();")
        c.members["submit"] = method("""
public String submit(String name, long amount) {
    repository.save(name);
    return service.create(name, amount).name();
}""")
        self.put(path, c)

    def new_repository(self, path: str) -> None:
        name, pkg = self.cls_name(path), self.pkg_of(path)
        c = JavaClass(pkg, name, f"public class {name}", "In-memory repository.")
        c.imports |= {f"{self.base}.persistence.DomainEntity", "java.util.ArrayList", "java.util.List"}
        c.members["rows"] = method("private final List<DomainEntity> rows = new ArrayList<>();")
        c.members["save"] = method("""
public DomainEntity save(String name) {
    DomainEntity e = new DomainEntity(rows.size() + 1L, name);
    rows.add(e);
    return e;
}""")
        c.members["count"] = method("""
public int count() {
    return rows.size();
}""")
        self.put(path, c)

    def new_application(self, path: str) -> None:
        c = JavaClass(self.base, "Application", "public final class Application", "Application entry point.")
        c.members["ctor"] = method("private Application() {\n}")
        c.members["name"] = method(f'public static String name() {{\n    return "{self.project}";\n}}')
        c.members["main"] = method("public static void main(String[] args) {\n    System.out.println(name());\n}")
        self.put(path, c)

    def new_facade(self, path: str) -> None:
        c = JavaClass(f"{self.base}.common", "ModuleFacade", "public class ModuleFacade",
                      "One entry point that labels ids for several modules.")
        self.put(path, c)

    def facade_calls(self, service_path: str, reasons: list[str]) -> None:
        facade_path = self.jpath("common/ModuleFacade")
        self.ensure(facade_path, reasons, "rename needs the facade that calls the renamed method")
        f = self.classes[facade_path]
        s = self.cls_name(service_path)
        key = "call:" + s
        if key not in f.members:
            f.imports.add(self.fqcn(service_path))
            var = s[0].lower() + s[1:]
            f.members["field:" + s] = method(f"private final {s} {var} = new {s}();")
            f.members[key] = method(f"""
public String label{s}(String id) {{
    return {var}.{self.label_name.get(service_path, 'label')}(id);
}}""")
            self.write(facade_path)
            reasons.append(f"ModuleFacade calls {s}.{self.label_name.get(service_path, 'label')} (call site the rename updates)")

    def new_policy(self, path: str) -> None:
        c = JavaClass(f"{self.base}.common", "SharedPolicy", "public final class SharedPolicy",
                      "Rules shared by several modules.")
        c.members["ctor"] = method("private SharedPolicy() {\n}")
        c.members["normalize"] = method("public static long normalize(long amount) {\n    return Math.max(0, amount);\n}")
        self.put(path, c)

    def new_policy_check(self, path: str) -> None:
        c = JavaClass(f"{self.base}.common", "SharedPolicyTest", "public final class SharedPolicyTest",
                      "Self-check of SharedPolicy. The dataset puts this file under src/main/java, so it is "
                      "ordinary code, not a JUnit test.")
        c.members["ctor"] = method("private SharedPolicyTest() {\n}")
        c.members["check"] = method("public static boolean check() {\n    return SharedPolicy.normalize(-1) == 0;\n}")
        self.put(path, c)

    def new_record(self, path: str) -> None:
        c = JavaClass(f"{self.base}.common", "DomainRecord", "public final class DomainRecord",
                      "The shared model every module exchanges.")
        c.members["fields"] = method("private final String module;\nprivate final String name;\nprivate final long amount;")
        c.members["ctor"] = method("""
public DomainRecord(String module, String name, long amount) {
    this.module = module;
    this.name = name;
    this.amount = amount;
}""")
        c.members["module"] = method("public String module() {\n    return module;\n}")
        c.members["name"] = method("public String name() {\n    return name;\n}")
        c.members["amount"] = method("public long amount() {\n    return amount;\n}")
        self.put(path, c)

    def new_mapper(self, path: str) -> None:
        c = JavaClass(f"{self.base}.common", "DomainRecordMapper", "public class DomainRecordMapper",
                      "Builds DomainRecords.")
        c.members["toRecord"] = method("""
public DomainRecord toRecord(String module, String name, long amount) {
    DomainRecord record = new DomainRecord(module, name, amount);
    return record;
}""")
        self.put(path, c)

    def new_module_controller(self, path: str) -> None:
        c = JavaClass(f"{self.base}.api", "ModuleController", "public class ModuleController",
                      "API entry point that forwards requests to the modules.")
        c.imports |= {"java.util.List", "java.util.ArrayList"}
        c.members["routes"] = method("""
public List<String> routes() {
    List<String> routes = new ArrayList<>();
    return routes;
}""")
        self.put(path, c)

    def controller_calls(self, service_path: str, reasons: list[str]) -> None:
        cpath = self.jpath("api/ModuleController")
        self.ensure(cpath, reasons, "API controller that calls module services")
        c = self.classes[cpath]
        s = self.cls_name(service_path)
        if "call:" + s not in c.members:
            c.imports.add(self.fqcn(service_path))
            var = s[0].lower() + s[1:]
            c.members = OrderedDict([("field:" + s, method(f"private final {s} {var} = new {s}();"))] + list(c.members.items()))
            c.members["call:" + s] = self.controller_method(service_path)
            self.write(cpath)
            reasons.append(f"ModuleController calls {s}.handle (call site the scenario changes)")

    def controller_method(self, service_path: str) -> str:
        s = self.cls_name(service_path)
        var = s[0].lower() + s[1:]
        if self.handle_variant[service_path] % 2 == 0:
            return method(f"public String handle{s}(String request) {{\n    return {var}.handle(request);\n}}")
        return method(f"public String handle{s}(String request) {{\n    return {var}.handle(request, true);\n}}")

    def new_adapter(self, path: str) -> None:
        c = JavaClass(f"{self.base}.config", "DependencyAdapter", "public class DependencyAdapter",
                      "Wraps third-party libraries.")
        c.members["describe"] = method('public String describe() {\n    return "adapter";\n}')
        self.put(path, c)

    def new_entity(self, path: str) -> None:
        c = JavaClass(f"{self.base}.persistence", "DomainEntity", "public class DomainEntity",
                      "Row of the domain_entity table.")
        c.members["fields"] = method("private final long id;\nprivate final String name;")
        c.members["ctor"] = method("public DomainEntity(long id, String name) {\n    this.id = id;\n    this.name = name;\n}")
        c.members["id"] = method("public long id() {\n    return id;\n}")
        c.members["name"] = method("public String name() {\n    return name;\n}")
        self.put(path, c)

    def new_security(self, path: str) -> None:
        c = JavaClass(f"{self.base}.security", "SecurityConfiguration", "public class SecurityConfiguration",
                      "Who may do what.")
        c.imports.add("java.util.Set")
        c.members["tokens"] = method("private final TokenService tokens = new TokenService();")
        c.members["roles"] = method('private static final Set<String> ROLES = Set.of("ADMIN", "USER");')
        c.members["permits"] = method("public boolean permits(String role) {\n    return ROLES.contains(role);\n}")
        c.members["issue"] = method("public String issueFor(String user) {\n    return tokens.issue(user);\n}")
        self.put(path, c)

    def new_token(self, path: str) -> None:
        c = JavaClass(f"{self.base}.security", "TokenService", "public class TokenService", "Issues access tokens.")
        c.members["ttl"] = method("public long ttlSeconds() {\n    return 3600;\n}")
        c.members["issue"] = method('public String issue(String user) {\n    return "token-" + user + "-" + ttlSeconds();\n}')
        self.put(path, c)

    def new_config(self, path: str) -> None:
        self.put(path, text=f"testpilot:\n  fixture:\n    project: {self.project}\n    revision: 0\n")

    def new_migration(self, path: str) -> None:
        self.put(path, text="-- domain_entity table\ncreate table if not exists domain_entity (id bigint primary key, "
                            "name varchar(200));\n")

    def new_doc(self, path: str) -> None:
        title = "Architecture" if path.startswith("docs/") else self.project
        self.put(path, text=f"# {title}\n\nSynthetic fixture for the TestPilot 400-scenario evaluation "
                            f"({self.domain}).\n")

    def render_pom(self) -> str:
        dep = ("""
        <dependency>
            <groupId>org.apiguardian</groupId>
            <artifactId>apiguardian-api</artifactId>
            <version>1.1.2</version>
        </dependency>""" if self.pom_dependency else "")
        return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <groupId>{self.base}</groupId>
    <artifactId>{self.project.lower()}</artifactId>
    <version>1.0.0-SNAPSHOT</version>

    <properties>
        <maven.compiler.release>21</maven.compiler.release>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <fixture.config.revision>{self.pom_revision}</fixture.config.revision>
    </properties>

    <dependencies>{dep}
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>6.1.3</version>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <version>3.5.4</version>
            </plugin>
        </plugins>
    </build>
</project>
"""

    def new_pom(self, path: str) -> None:
        self.put(path, text=self.render_pom())

    # -- scenario operations ---------------------------------------------------------------

    def apply(self, s: dict) -> tuple[list[str], list[str]]:
        """Applies one scenario. Returns (prep reasons, notes)."""
        k = s["sequence_number"]
        op = s["operation"]
        commit = s["github_push_event"]["commits"][0]
        action = {p: "added" for p in commit["added"]}
        action |= {p: "modified" for p in commit["modified"]}
        action |= {p: "removed" for p in commit["removed"]}
        files = s["changed_files"]
        prep: list[str] = []
        notes: list[str] = []

        # 1. preconditions (become the prep commit)
        for path in self.removed_last:
            if path not in self.present:
                self.ensure(path, prep, "removed by the previous scenario; later scenarios use it again")
        self.removed_last = []
        if op != "new_project_initialization" or k > 1:
            self.ensure("pom.xml", prep, "project build file")
        for p in files:
            role = self.role(p)
            if action[p] in ("modified", "removed") and p not in self.present:
                self.ensure(p, prep, f"{op} {action[p]} a file that does not exist yet")
            if action[p] == "added" and p in self.present:
                notes.append(f"{p} is listed as added but already exists: committed as a new version of the file")
            if role == "test" and action[p] == "modified":
                subj = self.subject_of(p)
                if subj.endswith((".java", ".yml")):
                    self.ensure(subj, prep, "class under test")
            if role == "service" and action[p] != "removed" and op not in ("add_new_module",):
                t = self.test_path_for(p)
                if t and t not in self.present and t not in files:
                    self.ensure(t, prep, f"test of {self.cls_name(p)}")
        services = [p for p in files if self.role(p) == "service"]
        if op == "rename_symbol":
            for p in services:
                self.facade_calls(p, prep)
        if op in ("change_method_signature", "delete_class_or_method"):
            for p in services:
                self.controller_calls(p, prep)
        if op == "add_new_module":
            for p in files:
                if self.role(p) in ("controller", "repository"):
                    self.ensure(self.jpath("persistence/DomainEntity"), prep, "entity used by repositories")
                    self.ensure(self.jpath("common/DomainRecordMapper"), prep, "shared model used by services")
                    self.ensure(self.jpath("common/DomainRecord"), prep, "shared model used by services")
        if op == "cross_module_feature":
            for p in services:
                t = self.test_path_for(p)
                self.ensure(p, prep, "service the feature spans")
                if t:
                    self.ensure(t, prep, "its test")
        if op == "remove_dependency" and not self.pom_dependency:
            self.pom_dependency = True
            self.write_pom()
            self.adapter_uses_library(True)
            prep.append("pom.xml gets the apiguardian-api dependency (so the scenario can remove it)")
        if op == "add_dependency" and self.pom_dependency:
            self.pom_dependency = False
            self.write_pom()
            self.adapter_uses_library(False)
            prep.append("pom.xml drops the apiguardian-api dependency (so the scenario can add it)")
        self.prep_reasons = prep   # committed by the caller

        return prep, notes

    def write_pom(self) -> None:
        self.put("pom.xml", text=self.render_pom())

    def adapter_uses_library(self, on: bool) -> None:
        path = self.jpath("config/DependencyAdapter")
        if path not in self.classes:
            return
        c = self.classes[path]
        if on:
            c.imports.add("org.apiguardian.api.API")
            c.header = "@API(status = API.Status.STABLE)\npublic class DependencyAdapter"
            c.members["describe"] = method('public String describe() {\n    return "adapter using apiguardian-api";\n}')
        else:
            c.imports.discard("org.apiguardian.api.API")
            c.header = "public class DependencyAdapter"
            c.members["describe"] = method('public String describe() {\n    return "adapter";\n}')
        if path in self.present:
            self.write(path)

    def change(self, s: dict) -> list[str]:
        """The scenario's own edit. Touches exactly the listed files. Returns notes."""
        k = s["sequence_number"]
        op = s["operation"]
        commit = s["github_push_event"]["commits"][0]
        removed = set(commit["removed"])
        files = s["changed_files"]
        notes: list[str] = []
        services = [p for p in files if self.role(p) == "service"]

        for p in files:
            if p in removed:
                self.remove(p)
                self.removed_last.append(p)
                continue
            role = self.role(p)
            handler = getattr(self, f"op_{op}", None)
            if handler is None:
                raise ValueError(f"no rule for operation {op}")
            done = handler(p, role, k, services)
            if done is False:
                raise ValueError(f"{s['scenario_id']}: rule for {op} does not cover {p} ({role})")
        return notes

    # Each op_<operation>(path, role, k, services) edits one listed file and returns None, or False if
    # it has no rule for that kind of file.

    def touch_test(self, p: str, k: int, why: str) -> None:
        """A real new test method in the test file p (for test files listed with a change)."""
        if p not in self.present:
            self.create(p, [], "listed test")
        c = self.classes[p]
        name = self.cls_name(p)
        if name == "ApplicationSmokeTest":
            body = f'assertFalse(Application.name().isBlank(), "{why} {k}");'
        elif name == "ApplicationConfigurationTest":
            body = f'assertTrue(config().contains("revision-{k}: {k}"), "{why} {k}");'
            c.members[f"case{k}"] = method(f"@Test\nvoid {why}{k}() throws Exception {{\n    {body}\n}}")
            self.write(p)
            return
        elif name == "DomainRecordMapperTest":
            body = f'assertEquals("alpha", mapper.toRecord("m", "alpha", {k}).name());'
        elif name == "ModuleControllerTest":
            body = "assertNotNull(controller.routes());"
        elif name == "DomainRepositoryTest":
            body = f'assertEquals({k}L, new DomainEntity({k}L, "n").id());'
        elif name == "SecurityConfigurationTest":
            body = f'assertTrue(security.issueFor("u{k}").contains("u{k}"));'
        else:
            body = f"assertEquals({k + 1}, service.total({k}, 1));"
        c.members[f"case{k}"] = method(f"@Test\nvoid {why}{k}() {{\n    {body}\n}}")
        self.write(p)

    def op_new_project_initialization(self, p, role, k, services):
        if role == "pom":
            self.write_pom()
        elif role == "Application":
            if p in self.present:
                self.classes[p].members["main"] = method(
                    f'public static void main(String[] args) {{\n    System.out.println(name() + " {k}");\n}}')
                self.write(p)
            else:
                self.new_application(p)
        elif role == "test" and self.cls_name(p) == "ApplicationSmokeTest":
            if p in self.present:
                self.touch_test(p, k, "smoke")
            else:
                self.new_test(p)
        elif role == "service":
            c = self.classes[p]
            c.members[f"onboarding{k}"] = method(f"public boolean onboardingCheck{k}() {{\n    return true;\n}}")
            self.write(p)
        else:
            return False

    def op_add_new_module(self, p, role, k, services):
        if p not in self.present and p not in self.classes:
            {"service": self.new_service, "controller": self.new_controller, "repository": self.new_repository,
             "test": self.new_test}[role](p)
            return
        if p not in self.present:
            self.write(p)
        c = self.classes[p]
        if role == "service":
            c.members[f"module{k}"] = method(f'public String moduleVersion{k}() {{\n    return "v{k}";\n}}')
        elif role == "controller":
            c.members[f"count{k}"] = method(f"public int stored{k}() {{\n    return repository.count();\n}}")
        elif role == "repository":
            c.members[f"clear{k}"] = method(f"public void clear{k}() {{\n    rows.clear();\n}}")
        elif role == "test":
            c.members[f"case{k}"] = method(
                f'@Test\nvoid moduleVersion{k}() {{\n    assertEquals("v{k}", service.moduleVersion{k}());\n}}')
        else:
            return False
        self.write(p)

    def op_expand_existing_module(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            c.members[f"expand{k}"] = method(f"""
public long discounted{k}(long amount) {{
    return amount - amount / {k % 7 + 3};
}}""")
        elif role == "test":
            c.members[f"expand{k}"] = method(f"""
@Test
void discounted{k}() {{
    assertEquals(100 - 100 / {k % 7 + 3}, service.discounted{k}(100));
}}""")
        else:
            return False
        self.write(p)

    TOTALS: tuple[str, ...] = ("return a + b;", "return Math.addExact(a, b);", "long sum = a + b;\n    return sum;",
              "return b + a;")

    def op_modify_existing_method(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            impl = self.TOTALS[(k // 20 + 1) % len(self.TOTALS)]
            if impl.replace("\n    ", " ") in c.members["total"].replace("\n        ", " "):
                impl = self.TOTALS[(k // 20 + 2) % len(self.TOTALS)]
            c.members["total"] = method(f"public long total(long a, long b) {{\n    {impl}\n}}")
        elif role == "test":
            c.members[f"total{k}"] = method(f"@Test\nvoid totalOfLargeNumbers{k}() {{\n    "
                                            f"assertEquals({k}000000L, service.total({k}000000L, 0));\n}}")
        else:
            return False
        self.write(p)

    def op_rename_symbol(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            old = self.label_name.get(p, "label")
            new = f"labelV{k}"
            body = c.members.pop("label")
            c.members["label"] = body.replace(f"String {old}(", f"String {new}(")
            self.label_name[p] = new
        elif role == "test":
            subject = self.subject_of(p)
            new = self.label_name.get(subject, f"labelV{k}")
            c.members["label"] = re.sub(r"service\.\w+\(\"7\"\)", f'service.{new}("7")', c.members["label"])
        elif role == "ModuleFacade":
            for sp in services:
                s = self.cls_name(sp)
                key = "call:" + s
                if key in c.members:
                    c.members[key] = re.sub(r"\.\w+\(id\)", f".{self.label_name[sp]}(id)", c.members[key])
        else:
            return False
        self.write(p)

    def op_extract_shared_component(self, p, role, k, services):
        c = self.classes[p]
        if role == "SharedPolicy":
            c.members[f"rule{k}"] = method(f"""
public static long capped{k}(long amount) {{
    return Math.min(normalize(amount), {k}_000_000L);
}}""")
        elif role == "SharedPolicyTest":
            c.members["check"] = method(f"public static boolean check() {{\n    return SharedPolicy.capped{k}(-1) == 0;\n}}")
        elif role == "service":
            c.imports.add(f"{self.base}.common.SharedPolicy")
            self.amount_expr[p] = f"SharedPolicy.capped{k}(amount)"
            self.render_create(p)
        else:
            return False
        self.write(p)

    def op_change_shared_model(self, p, role, k, services):
        c = self.classes[p]
        if role == "DomainRecord":
            c.members[f"attr{k}"] = method(f"""
private String attribute{k} = "";

public String attribute{k}() {{
    return attribute{k};
}}

public DomainRecord withAttribute{k}(String value) {{
    this.attribute{k} = value;
    return this;
}}""")
        elif role == "DomainRecordMapper":
            self.mapper_attrs.append(k)
            sets = "".join(f'\n    record.withAttribute{a}(module + "/" + name);' for a in self.mapper_attrs)
            c.members["toRecord"] = method(f"""
public DomainRecord toRecord(String module, String name, long amount) {{
    DomainRecord record = new DomainRecord(module, name, amount);{sets}
    return record;
}}""")
        elif role == "test":
            c.members[f"attr{k}"] = method(f"""
@Test
void setsAttribute{k}() {{
    assertEquals("m/alpha", mapper.toRecord("m", "alpha", 1).attribute{k}());
}}""")
        else:
            return False
        self.write(p)

    def op_add_new_variable(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            c.members[f"scale{k}"] = method(f"private final long scale{k} = 1L;")
            c.members["total"] = method(f"public long total(long a, long b) {{\n    return (a + b) * scale{k};\n}}")
        elif role == "test":
            c.members[f"scale{k}"] = method(f"@Test\nvoid totalKeepsScale{k}() {{\n    assertEquals({2 * k}, service.total({k}, {k}));\n}}")
        else:
            return False
        self.write(p)

    def op_change_method_signature(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            self.handle_variant[p] += 1
            m = self.service_module(p)
            if self.handle_variant[p] % 2 == 1:
                c.members["handle"] = method(f"""
public String handle(String request, boolean audited) {{
    return "{m} handled " + request + (audited ? " (audited)" : "");
}}""")
            else:
                c.members["handle"] = method(f'public String handle(String request) {{\n    return "{m} handled " + request;\n}}')
        elif role == "ModuleController":
            for sp in services:
                c.members["call:" + self.cls_name(sp)] = self.controller_method(sp)
        elif role == "test":
            for sp in services:
                s = self.cls_name(sp)
                c.members[f"call{s}{k}"] = method(f"""
@Test
void forwardsTo{s}{k}() {{
    assertTrue(controller.handle{s}("r{k}").contains("r{k}"));
}}""")
        else:
            return False
        self.write(p)

    def op_add_dependency(self, p, role, k, services):
        if role == "pom":
            self.pom_dependency = True
            self.write_pom()
        elif role == "DependencyAdapter":
            self.adapter_uses_library(True)
        else:
            return False

    def op_remove_dependency(self, p, role, k, services):
        if role == "pom":
            self.pom_dependency = False
            self.write_pom()
        elif role == "DependencyAdapter":
            self.adapter_uses_library(False)
        else:
            return False

    def op_change_configuration(self, p, role, k, services):
        if role == "config":
            self.config_revisions.append(k)
            revisions = "".join(f"    revision-{r}: {r}\n" for r in self.config_revisions)
            self.put(p, text=f"testpilot:\n  fixture:\n    project: {self.project}\n{revisions}"
                             f"    cache-seconds: {60 + k}\n")
        elif role == "pom":
            self.pom_revision = k
            self.write_pom()
        elif role == "test":
            self.touch_test(p, k, "configurationRevision")
        else:
            return False

    def op_add_or_modify_test_only(self, p, role, k, services):
        if role != "test":
            return False
        self.touch_test(p, k, "extraCase")

    def op_documentation_only(self, p, role, k, services):
        if role != "doc":
            return False
        self.put(p, text=self.text[p] + f"\nUpdate {k}: documentation only.\n")

    def op_comment_or_format_only(self, p, role, k, services):
        if role not in ("service", "controller", "repository") and role not in SPECIAL:
            return False
        c = self.classes[p]
        c.comments.append(f"Note {k}: formatting and comments only, no behaviour change.")
        self.write(p)

    def op_bug_fix_with_regression_test(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            self.guards[p].append(200 + k)
            self.render_create(p)
        elif role == "test":
            c.members[f"bug{k}"] = method(f"""
@Test
void rejectsOverlongNames{k}() {{
    assertThrows(IllegalArgumentException.class, () -> service.create("x".repeat({201 + k}), 1));
}}""")
        else:
            return False
        self.write(p)

    def op_cross_module_feature(self, p, role, k, services):
        c = self.classes[p]
        if role == "service":
            i = services.index(p)
            nxt = services[(i + 1) % len(services)]
            n = self.cls_name(nxt)
            if self.pkg_of(nxt) != self.pkg_of(p):
                c.imports.add(self.fqcn(nxt))
            c.members[f"cross{k}"] = method(f"public long crossTotal{k}(long v) {{\n    return new {n}().total(v, {k});\n}}")
        elif role == "test":
            c.members[f"cross{k}"] = method(f"@Test\nvoid crossTotal{k}() {{\n    assertEquals({k + 5}, service.crossTotal{k}(5));\n}}")
        else:
            return False
        self.write(p)

    def op_add_database_migration(self, p, role, k, services):
        if role == "migration":
            existing = self.text.get(p, "") if p in self.present else ""
            self.put(p, text=existing + f"alter table domain_entity add column attribute_{k} varchar(100);\n")
        elif role == "DomainEntity":
            c = self.classes[p]
            c.members[f"attr{k}"] = method(f"""
private String attribute{k};

public String attribute{k}() {{
    return attribute{k};
}}

public void setAttribute{k}(String value) {{
    this.attribute{k} = value;
}}""")
            self.write(p)
        elif role == "test":
            c = self.classes[p]
            c.members[f"attr{k}"] = method(f"""
@Test
void storesAttribute{k}() {{
    DomainEntity e = new DomainEntity(1L, "alpha");
    e.setAttribute{k}("x");
    assertEquals("x", e.attribute{k}());
}}""")
            self.write(p)
        else:
            return False

    def op_security_sensitive_change(self, p, role, k, services):
        c = self.classes[p]
        if role == "SecurityConfiguration":
            self.security_roles.append(f"AUDITOR{k}")
            roles = ", ".join(f'"{r}"' for r in ["ADMIN", "USER", *self.security_roles])
            c.members["roles"] = method(f"private static final Set<String> ROLES = Set.of({roles});")
        elif role == "TokenService":
            c.members["ttl"] = method(f"public long ttlSeconds() {{\n    return {900 + k};\n}}")
        elif role == "test":
            c.members[f"sec{k}"] = method(f"""
@Test
void permitsAuditor{k}() {{
    assertTrue(security.permits("AUDITOR{k}"));
}}""")
        else:
            return False
        self.write(p)

    def op_delete_class_or_method(self, p, role, k, services):
        return False   # only removals in this dataset; handled in change()


TEST_OF_SUBJECT = {"ModuleControllerTest": "api/ModuleController", "DomainRepositoryTest": "persistence/DomainEntity",
                   "SecurityConfigurationTest": "security/SecurityConfiguration", "ApplicationSmokeTest": "Application"}


def when(s: dict, offset: int = 0) -> str:
    ts = s["github_push_event"]["commits"][0]["timestamp"]
    if offset:   # prep commits: one second earlier
        from datetime import datetime, timedelta
        t = datetime.fromisoformat(ts) - timedelta(seconds=offset)
        return t.isoformat()
    return ts


def build(out: Path) -> dict:
    rows = [json.loads(line) for line in INPUT.read_text().splitlines() if line.strip()]
    by_repo: dict[str, list[dict]] = defaultdict(list)
    for r in rows:
        by_repo[r["source_repository"]].append(r)
    manifest = {"input_sha256": subprocess.run(["sha256sum", str(INPUT)], check=True, capture_output=True, text=True).stdout.split()[0],
                "projects": {}, "scenarios": []}
    for source, scenarios in by_repo.items():
        scenarios.sort(key=lambda r: r["sequence_number"])
        repo = out / source.split("/")[1]
        if repo.exists():
            shutil.rmtree(repo)
        repo.mkdir(parents=True)
        subprocess.run(["git", "init", "-q", "-b", "main", str(repo)], check=True)
        fx = Fixture(repo, scenarios)
        manifest["projects"][source] = {"repo": str(repo), "base_package": fx.base, "project": fx.project}
        for s in scenarios:
            prep, notes = fx.apply(s)
            prep_sha = fx.commit(f"[fixture prep for {s['scenario_id']}] " + "; ".join(prep)[:2000], when(s, 1)) \
                if prep else None
            if prep and prep_sha is None:
                notes.append("prep produced no file change")
            before = fx.git("rev-parse", "HEAD") if (repo / ".git" / "refs" / "heads" / "main").exists() else None
            fx.change(s)
            after = fx.commit(s["commit_message"], when(s))
            entry = {"scenario_id": s["scenario_id"], "source_repository": source, "sequence_number": s["sequence_number"],
                     "before": before, "after": after, "prep_commit": prep_sha, "prep_reasons": prep, "notes": notes,
                     "placeholder_before": s["github_push_event"]["before"],
                     "placeholder_after": s["github_push_event"]["after"]}
            if after is None:
                entry["notes"].append("MATERIALIZATION PRODUCED NO CHANGE: scenario commit is empty")
            changed = fx.git("diff", "--name-only", before, after).splitlines() if (before and after) else \
                (fx.git("show", "--name-only", "--format=", after).splitlines() if after else [])
            entry["files_in_commit"] = sorted(changed)
            entry["files_match_dataset"] = sorted(changed) == sorted(s["changed_files"])
            manifest["scenarios"].append(entry)
    return manifest


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=HERE / "work" / "repos")
    args = ap.parse_args()
    manifest = build(args.out)
    (args.out.parent / "manifest.json").write_text(json.dumps(manifest, indent=1))
    ok = sum(e["files_match_dataset"] for e in manifest["scenarios"])
    preps = sum(1 for e in manifest["scenarios"] if e["prep_commit"])
    print(f"{len(manifest['scenarios'])} scenario commits; {ok} touch exactly the dataset's files; "
          f"{preps} scenarios needed a prep commit")
    for e in manifest["scenarios"]:
        if not e["files_match_dataset"]:
            print("  MISMATCH", e["scenario_id"], e["files_in_commit"])


if __name__ == "__main__":
    main()

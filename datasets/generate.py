#!/usr/bin/env python3
"""Generates the TestPilot evaluation dataset: about 400 labelled code update records.

THE DATA IS SYNTHETIC. The projects are small Java projects written by this script for six domains
(e-commerce, finance, healthcare, inventory, logistics, education), two projects per domain. Each
project is a real git repository: the script makes about 35 pushes to each (one or two commits per
push), each push being one kind of change (modify a method, expand a module, add unrelated code,
change a shared utility, ...). For each push it builds the code update record with exactly the git
commands the TestPilot GitHub Action runs (action/testpilot.py), so the records have the same
format as live ones.

Which tests each change really affects (the ground truth) is measured afterwards by label.py, which
compiles every version and runs every test class under JaCoCo.

    python datasets/generate.py            # writes datasets/work/<project> (git repos, ignored)
                                           # and datasets/data/<project>.jsonl.gz (records)
"""

from __future__ import annotations

import argparse
import gzip
import importlib.util
import json
import os
import random
import re
import shutil
import subprocess
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO_ROOT = ROOT.parent
UPDATES_PER_PROJECT = 34
SYNTHETIC_OWNER = "testpilot-synthetic"   # not a real GitHub account: records are generated

_spec = importlib.util.spec_from_file_location("testpilot_action", REPO_ROOT / "action" / "testpilot.py")
action = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(action)

# --------------------------------------------------------------------------- domains

DOMAINS = {
    "ecommerce": ("CheckoutFacade", [
        ("Product", "calculateStockValue", "isInStock"), ("Order", "calculateOrderValue", "isShippable"),
        ("Cart", "calculateCartTotal", "isCheckoutReady"), ("Customer", "calculateLifetimeValue", "isLoyalCustomer"),
        ("Coupon", "calculateDiscountPool", "isRedeemable"), ("Shipment", "calculateFreightCost", "isDeliverable"),
        ("Review", "calculateRatingWeight", "isPublishable"), ("Payment", "calculateCapturedAmount", "isSettled")]),
    "finance": ("LedgerFacade", [
        ("Account", "calculateBalance", "isInGoodStanding"), ("Loan", "calculateOutstandingPrincipal", "isApprovable"),
        ("Transaction", "calculateTransactionVolume", "isCleared"), ("Invoice", "calculateReceivables", "isOverdue"),
        ("Budget", "calculateAllocatedFunds", "isWithinLimit"), ("Portfolio", "calculateMarketValue", "isRebalanceDue"),
        ("Card", "calculateCreditExposure", "isActiveCard"), ("TaxReturn", "calculateTaxDue", "isFileable")]),
    "healthcare": ("CareFacade", [
        ("Patient", "calculateCareCost", "isAdmittable"), ("Appointment", "calculateBookedMinutes", "isConfirmable"),
        ("Prescription", "calculateDosageTotal", "isRefillable"), ("LabTest", "calculateLabCharges", "isResultReady"),
        ("Ward", "calculateBedOccupancy", "hasCapacity"), ("Doctor", "calculateConsultHours", "isAvailable"),
        ("Claim", "calculateClaimAmount", "isClaimPayable"), ("Vaccine", "calculateDosesGiven", "isDueForBooster")]),
    "inventory": ("InventoryFacade", [
        ("Item", "calculateStockValue", "needsReorder"), ("Supplier", "calculateSupplyVolume", "isPreferredSupplier"),
        ("PurchaseOrder", "calculatePurchaseTotal", "isReceivable"), ("Warehouse", "calculateStoredUnits", "hasFreeSpace"),
        ("StorageBin", "calculateBinLoad", "isOverloaded"), ("StockMove", "calculateMovedUnits", "isReconciled"),
        ("Batch", "calculateBatchValue", "isExpired"), ("StockAudit", "calculateVariance", "isAuditPassed")]),
    "logistics": ("DispatchFacade", [
        ("Route", "calculateRouteDistance", "isOptimal"), ("Vehicle", "calculateFuelCost", "isRoadworthy"),
        ("Driver", "calculateDrivingHours", "isOnDuty"), ("Parcel", "calculateParcelWeight", "isTrackable"),
        ("Depot", "calculateThroughput", "isOperational"), ("Delivery", "calculateDeliveryCharges", "isOnTime"),
        ("Manifest", "calculateManifestValue", "isSealed"), ("Toll", "calculateTollTotal", "isPrepaid")]),
    "education": ("CampusFacade", [
        ("Student", "calculateTuitionDue", "isEnrolled"), ("Course", "calculateCreditHours", "isOpenForEnrolment"),
        ("Exam", "calculateExamScore", "isPassed"), ("Teacher", "calculateTeachingLoad", "isAssignable"),
        ("Classroom", "calculateSeatUsage", "isBookable"), ("Assignment", "calculateSubmissionCount", "isLate"),
        ("Scholarship", "calculateAwardTotal", "isEligible"), ("LibraryLoan", "calculateLoanFees", "isRenewable")]),
}

PROJECTS = [  # (project, domain, java package, seed)
    ("shopwave", "ecommerce", "com.shopwave", 11), ("cartify", "ecommerce", "io.cartify", 12),
    ("ledgerly", "finance", "com.ledgerly", 21), ("loanbridge", "finance", "org.loanbridge", 22),
    ("medtrack", "healthcare", "com.medtrack", 31), ("clinicflow", "healthcare", "io.clinicflow", 32),
    ("stockpile", "inventory", "com.stockpile", 41), ("warehousepro", "inventory", "net.warehousepro", 42),
    ("routeline", "logistics", "com.routeline", 51), ("fleetops", "logistics", "io.fleetops", 52),
    ("campusdesk", "education", "edu.campusdesk", 61), ("gradebook", "education", "org.gradebook", 62),
]

AUTHORS = [("Asha Rao", "asha.rao@example.com"), ("Daniel Okafor", "daniel.okafor@example.com"),
           ("Mei Lin", "mei.lin@example.com"), ("Tomás Silva", "tomas.silva@example.com"),
           ("Priya Nair", "priya.nair@example.com")]

CHANGE_WEIGHTS = {
    "MODIFY_METHOD": 18, "EXPAND_MODULE": 14, "NEW_UNRELATED_CODE": 8, "NEW_CODE_WIRED": 8,
    "DEPENDENT_MODULE": 9, "MODIFY_MODEL": 9, "SIGNATURE_CHANGE": 6, "TEST_ONLY": 7,
    "BUILD_CHANGE": 4, "DOCS_ONLY": 6, "MULTI_MODULE": 7, "REFACTOR": 4,
}

# --------------------------------------------------------------------------- project model


def cap(s: str) -> str:
    return s[0].upper() + s[1:]


def lower(s: str) -> str:
    return s[0].lower() + s[1:]


@dataclass
class Entity:
    name: str
    valid_variant: int = 0
    total_variant: int = 0
    extra_fields: list[tuple[str, str, str]] = field(default_factory=list)  # (type, name, default)
    doc: str = ""


@dataclass
class Service:
    entity: str
    calc: str
    check: str
    other: str | None = None             # entity name of the service this one uses
    uses_validation: bool = False
    filters: list[str] = field(default_factory=list)
    extras: list[str] = field(default_factory=list)
    check_min: int = 1
    check_active: bool = False
    extra_methods: list[str] = field(default_factory=list)   # keys of EXTRA_METHODS
    refactored: bool = False
    doc: str = ""
    tests: list[tuple[str, list[str]]] = field(default_factory=list)  # extra test methods
    sample_amount: int = 1200
    sample_quantity: int = 2


@dataclass
class Project:
    name: str
    domain: str
    base: str
    facade: str
    entities: dict[str, Entity]
    services: dict[str, Service]            # by entity name, in dependency order
    facade_uses: list[str]
    repo_tests: list[str]
    entity_tests: list[str]
    money_variant: int = 0
    round_variant: int = 0
    validation_variant: int = 0
    rules: dict[str, tuple[int, str]] = field(default_factory=dict)        # class -> (cap, wired into)
    unrelated: dict[str, tuple[list[str], bool]] = field(default_factory=dict)  # class -> (fields, has test)
    junit_version: str = "6.1.3"
    surefire_version: str = "3.5.2"
    readme_notes: list[str] = field(default_factory=list)
    hub_tests: list[tuple[str, list[str]]] = field(default_factory=list)


EXTRA_METHODS = {
    "averageAmount": """    public long averageAmount() {
        List<{E}> all = repository.findAll();
        if (all.isEmpty()) {
            return 0;
        }
        long sum = 0;
        for ({E} item : all) {
            sum += item.getAmountCents();
        }
        return sum / all.size();
    }""",
    "countActive": """    public int countActive() {
        int active = 0;
        for ({E} item : repository.findAll()) {
            if (item.isActive()) {
                active++;
            }
        }
        return active;
    }""",
    "findByName": """    public Optional<{E}> findByName(String name) {
        return repository.findAll().stream()
                .filter(item -> item.getName().equalsIgnoreCase(name))
                .findFirst();
    }""",
    "maxQuantity": """    public int maxQuantity() {
        int max = 0;
        for ({E} item : repository.findAll()) {
            max = Math.max(max, item.getQuantity());
        }
        return max;
    }""",
    "totalWithRate": """    public long totalWithRate(int basisPoints) {
        return MoneyMath.applyRate({calc}(), basisPoints);
    }""",
    "deactivate": """    public boolean deactivate(String id) {
        return repository.findById(id).map(item -> {
            item.setActive(false);
            return true;
        }).orElse(false);
    }""",
    "namesAbove": """    public List<String> namesAbove(long thresholdCents) {
        List<String> names = new ArrayList<>();
        for ({E} item : repository.findAll()) {
            if (item.getAmountCents() > thresholdCents) {
                names.add(item.getName());
            }
        }
        return names;
    }""",
}

EXTRA_METHOD_TESTS = {
    "averageAmount": ("computesAverageAmount", ["assertTrue(service.averageAmount() >= 0);"]),
    "countActive": ("countsActiveItems", ["assertEquals(1, service.countActive());"]),
    "findByName": ("findsItemByName", ["assertTrue(service.findByName(\"first\").isPresent());"]),
    "maxQuantity": ("findsLargestQuantity", ["assertTrue(service.maxQuantity() >= 1);"]),
    "totalWithRate": ("appliesRateToTotal", ["assertTrue(service.totalWithRate(150) >= 0);"]),
    "deactivate": ("deactivatesItem", ["assertTrue(service.deactivate(\"t1\"));"]),
    "namesAbove": ("listsNamesAboveThreshold", ["assertNotNull(service.namesAbove(100));"]),
}

FILTERS = ["if (!item.isActive()) {\n                continue;\n            }",
           "if (item.getQuantity() <= 0) {\n                continue;\n            }",
           "if (item.getAmountCents() > 5_000_000) {\n                continue;\n            }"]

VALID_VARIANTS = [
    "return id != null && !name.isBlank() && amountCents >= 0 && quantity >= 0;",
    "return id != null && !name.isBlank() && amountCents >= 0 && quantity >= 0 && quantity <= 100_000;",
    "if (id == null || name.isBlank()) {\n            return false;\n        }\n        return amountCents >= 0 && quantity >= 0;",
    "return id != null && !id.isBlank() && !name.isBlank() && amountCents >= 0 && quantity >= 0;",
]
TOTAL_VARIANTS = [
    "return amountCents * quantity;",
    "return active ? amountCents * quantity : 0;",
    "long total = amountCents * quantity;\n        return Math.max(total, 0);",
    "return Math.multiplyExact(amountCents, (long) quantity);",
]
MONEY_VARIANTS = [
    "return amountCents + amountCents * basisPoints / 10_000;",
    "return amountCents + Math.round(amountCents * (basisPoints / 10_000.0));",
    "long delta = amountCents * basisPoints / 10_000;\n        return amountCents + delta;",
    "if (basisPoints == 0) {\n            return amountCents;\n        }\n        return amountCents + amountCents * basisPoints / 10_000;",
]
ROUND_VARIANTS = [
    "return amountCents - (amountCents % unit);",
    "if (unit <= 0) {\n            return amountCents;\n        }\n        return amountCents - (amountCents % unit);",
    "return (amountCents / unit) * unit;",
]
VALIDATION_VARIANTS = [
    "if (value == null || value.isBlank()) {\n            throw new IllegalArgumentException(field + \" must not be blank\");\n        }\n        return value;",
    "if (value == null || value.trim().isEmpty()) {\n            throw new IllegalArgumentException(field + \" is required\");\n        }\n        return value.trim();",
    "if (value == null || value.isBlank()) {\n            throw new IllegalArgumentException(\"Missing value for \" + field);\n        }\n        return value;",
]
RULE_WORDS = ["SeasonalCap", "RiskCeiling", "ComplianceLimit", "FairUsePolicy", "PeakSurcharge",
              "LoyaltyBonus", "AuditThreshold", "RegionalAdjustment", "VolumeDiscount", "SafetyMargin"]
UNRELATED_WORDS = ["ExportFormatter", "MetricsSnapshot", "AuditTrail", "FeatureFlags", "NotificationTemplate",
                   "ReportScheduler", "CsvColumnMapper", "LocaleSettings", "RetryBudget", "ArchivePolicy"]
DOC_LINES = ["Keeps the business rules for {e} records in one place.",
             "Service methods used by the {d} back office.",
             "All amounts are in cents to avoid rounding errors.",
             "Thread-safety is the caller's responsibility.",
             "See the README for how {e} totals are reported."]


def new_project(name: str, domain: str, base: str, seed: int) -> tuple[Project, random.Random]:
    rnd = random.Random(seed)
    facade, pool = DOMAINS[domain]
    chosen = rnd.sample(pool, rnd.randint(6, 8))
    entities = {e: Entity(e, doc=rnd.choice(DOC_LINES)) for e, _, _ in chosen}
    services: dict[str, Service] = {}
    for i, (e, calc, check) in enumerate(chosen):
        s = Service(e, calc, check, uses_validation=rnd.random() < 0.6, check_min=rnd.randint(1, 3),
                    doc=rnd.choice(DOC_LINES), sample_amount=rnd.choice([800, 1200, 2500, 4999]),
                    sample_quantity=rnd.randint(1, 4))
        if i >= 2 and rnd.random() < 0.5:
            s.other = rnd.choice([c[0] for c in chosen[:i]])
        if rnd.random() < 0.45:
            s.extras.append("total = MoneyMath.applyRate(total, %d);" % rnd.choice([150, 250, 500, 800]))
        if rnd.random() < 0.3:
            s.extras.append("total = MoneyMath.roundDown(total, %d);" % rnd.choice([10, 50, 100]))
        services[e] = s
    names = list(entities)
    return Project(name, domain, base, facade, entities, services, facade_uses=rnd.sample(names, 3),
                   repo_tests=rnd.sample(names, len(names) // 2),
                   entity_tests=rnd.sample(names, 2)), rnd


# --------------------------------------------------------------------------- rendering


def java_file(p: Project, pkg: str, cls: str, body: str, test: bool = False, extra_imports=()) -> str:
    """A Java file with the imports its text needs (project classes and java.util)."""
    imports: set[str] = set(extra_imports)
    known = class_packages(p)
    for other, other_pkg in known.items():
        if other_pkg != pkg and other != cls and re.search(r"\b%s\b" % other, body):
            imports.add(f"{p.base}.{other_pkg}.{other}")
    for token, imp in (("List<", "java.util.List"), ("Optional<", "java.util.Optional"),
                       ("ArrayList", "java.util.ArrayList"), ("LinkedHashMap", "java.util.LinkedHashMap"),
                       ("Map<", "java.util.Map")):
        if token in body:
            imports.add(imp)
    lines = [f"package {p.base}.{pkg};", ""]
    normal = sorted(i for i in imports if not i.startswith("static "))
    statics = sorted(i for i in imports if i.startswith("static "))
    lines += [f"import {i};" for i in normal]
    if statics:
        lines += [""] + [f"import {i};" for i in statics]
    if imports:
        lines.append("")
    return "\n".join(lines) + body.rstrip() + "\n"


def class_packages(p: Project) -> dict[str, str]:
    out = {}
    for e in p.entities:
        out[e] = "model"
        out[f"{e}Repository"] = "repo"
        out[f"{e}Service"] = "service"
    out["MoneyMath"] = out["Validation"] = "util"
    out[p.facade] = "app"
    for r in p.rules:
        out[r] = "rules"
    for u in p.unrelated:
        out[u] = "extra"
    return out


def render_entity(p: Project, e: Entity) -> str:
    extra_f = "".join(f"    private {t} {n} = {d};\n" for t, n, d in e.extra_fields)
    extra_m = "".join(f"""
    public {t} get{cap(n)}() {{
        return {n};
    }}

    public void set{cap(n)}({t} {n}) {{
        this.{n} = {n};
    }}
""" for t, n, _ in e.extra_fields)
    body = f"""
/**
 * A {e.name} record. {e.doc.format(e=e.name, d=p.domain)}
 */
public class {e.name} {{
    private final String id;
    private final String name;
    private final long amountCents;
    private final int quantity;
    private boolean active = true;
{extra_f}
    public {e.name}(String id, String name, long amountCents, int quantity) {{
        this.id = id;
        this.name = name;
        this.amountCents = amountCents;
        this.quantity = quantity;
    }}

    public String getId() {{
        return id;
    }}

    public String getName() {{
        return name;
    }}

    public long getAmountCents() {{
        return amountCents;
    }}

    public int getQuantity() {{
        return quantity;
    }}

    public boolean isActive() {{
        return active;
    }}

    public void setActive(boolean active) {{
        this.active = active;
    }}
{extra_m}
    public boolean isValid() {{
        {VALID_VARIANTS[e.valid_variant]}
    }}

    public long lineTotal() {{
        {TOTAL_VARIANTS[e.total_variant]}
    }}
}}
"""
    return java_file(p, "model", e.name, body)


def render_repository(p: Project, e: str) -> str:
    body = f"""
/**
 * Keeps {e} records in memory, in insertion order.
 */
public class {e}Repository {{
    private final Map<String, {e}> items = new LinkedHashMap<>();

    public {e} save({e} item) {{
        items.put(item.getId(), item);
        return item;
    }}

    public Optional<{e}> findById(String id) {{
        return Optional.ofNullable(items.get(id));
    }}

    public List<{e}> findAll() {{
        return new ArrayList<>(items.values());
    }}

    public boolean delete(String id) {{
        return items.remove(id) != null;
    }}

    public int count() {{
        return items.size();
    }}
}}
"""
    return java_file(p, "repo", f"{e}Repository", body)


def render_service(p: Project, s: Service) -> str:
    e = s.entity
    fields = f"    private final {e}Repository repository;\n"
    params = f"{e}Repository repository"
    assigns = "        this.repository = repository;\n"
    if s.other:
        o = lower(s.other)
        fields += f"    private final {s.other}Service {o}Service;\n"
        params += f", {s.other}Service {o}Service"
        assigns += f"        this.{o}Service = {o}Service;\n"
    validation = '        Validation.requireNonBlank(name, "name");\n' if s.uses_validation else ""
    filters = "".join(f"            {f}\n" for f in s.filters)
    extras = "".join(f"        {x}\n" for x in s.extras)
    if s.refactored:
        calc_body = f"""        long total = sumLineTotals();
{extras}        return total;
    }}

    private long sumLineTotals() {{
        long total = 0;
        for ({e} item : repository.findAll()) {{
{filters}            total += item.lineTotal();
        }}
        return total;"""
    else:
        calc_body = f"""        long total = 0;
        for ({e} item : repository.findAll()) {{
{filters}            total += item.lineTotal();
        }}
{extras}        return total;"""
    active = " && item.isActive()" if s.check_active else ""
    combined = ""
    if s.other:
        os_ = p.services[s.other]
        combined = f"""
    public long combinedWith{s.other}() {{
        return {s.calc}() + {lower(s.other)}Service.{os_.calc}();
    }}
"""
    extra_methods = "".join("\n" + EXTRA_METHODS[m].replace("{E}", e).replace("{calc}", s.calc) + "\n"
                            for m in s.extra_methods)
    body = f"""
/**
 * {e} operations. {s.doc.format(e=e, d=p.domain)}
 */
public class {e}Service {{
{fields}
    public {e}Service({params}) {{
{assigns}    }}

    public {e} register(String id, String name, long amountCents, int quantity) {{
{validation}        {e} item = new {e}(id, name, amountCents, quantity);
        repository.save(item);
        return item;
    }}

    public int count() {{
        return repository.count();
    }}

    public long {s.calc}() {{
{calc_body}
    }}

    public boolean {s.check}(String id) {{
        return repository.findById(id)
                .map(item -> item.isValid() && item.getQuantity() >= {s.check_min}{active})
                .orElse(false);
    }}
{combined}{extra_methods}}}
"""
    return java_file(p, "service", f"{e}Service", body)


def render_money(p: Project) -> str:
    return java_file(p, "util", "MoneyMath", f"""
/**
 * Money arithmetic in cents.
 */
public final class MoneyMath {{
    private MoneyMath() {{
    }}

    public static long applyRate(long amountCents, int basisPoints) {{
        {MONEY_VARIANTS[p.money_variant]}
    }}

    public static long roundDown(long amountCents, long unit) {{
        {ROUND_VARIANTS[p.round_variant]}
    }}

    public static long percentOf(long amountCents, int percent) {{
        return amountCents * percent / 100;
    }}
}}
""")


def render_validation(p: Project) -> str:
    return java_file(p, "util", "Validation", f"""
/**
 * Input checks shared by the services.
 */
public final class Validation {{
    private Validation() {{
    }}

    public static String requireNonBlank(String value, String field) {{
        {VALIDATION_VARIANTS[p.validation_variant]}
    }}

    public static long requireNonNegative(long value, String field) {{
        if (value < 0) {{
            throw new IllegalArgumentException(field + " must not be negative");
        }}
        return value;
    }}
}}
""")


def render_facade(p: Project) -> str:
    svcs = [p.services[e] for e in p.facade_uses]
    fields = "".join(f"    private final {s.entity}Service {lower(s.entity)}Service;\n" for s in svcs)
    params = ", ".join(f"{s.entity}Service {lower(s.entity)}Service" for s in svcs)
    assigns = "".join(f"        this.{lower(s.entity)}Service = {lower(s.entity)}Service;\n" for s in svcs)
    total = " + ".join(f"{lower(s.entity)}Service.{s.calc}()" for s in svcs)
    counts = ' + " / " + '.join(f"{lower(s.entity)}Service.count()" for s in svcs)
    a, b = svcs[0], svcs[1]
    return java_file(p, "app", p.facade, f"""
/**
 * Entry point used by the {p.domain} application screens.
 */
public class {p.facade} {{
{fields}
    public {p.facade}({params}) {{
{assigns}    }}

    public long grandTotal() {{
        return {total};
    }}

    public String summary() {{
        return "{p.domain}: " + {counts};
    }}

    public boolean readyFor(String id) {{
        return {lower(a.entity)}Service.{a.check}(id) || {lower(b.entity)}Service.{b.check}(id);
    }}
}}
""")


def render_rule(p: Project, name: str, limit: int) -> str:
    return java_file(p, "rules", name, f"""
/**
 * Business rule: totals above {limit} cents are capped.
 */
public class {name} {{
    private final long limitCents;

    public {name}() {{
        this.limitCents = {limit}L;
    }}

    public long adjust(long totalCents) {{
        return Math.min(totalCents, limitCents);
    }}

    public boolean applies(long totalCents) {{
        return totalCents > limitCents;
    }}
}}
""")


def render_unrelated(p: Project, name: str, fields: list[str]) -> str:
    decl = "".join(f"    private int {f} = {i + 1};\n" for i, f in enumerate(fields))
    total = " + ".join(fields)
    return java_file(p, "extra", name, f"""
/**
 * {name}: new code that nothing else uses yet.
 */
public class {name} {{
{decl}
    public int total() {{
        return {total};
    }}

    public String describe() {{
        return "{name}(" + total() + ")";
    }}
}}
""")


def service_ctor(p: Project, e: str) -> str:
    s = p.services[e]
    args = f"new {e}Repository()"
    if s.other:
        args += ", " + service_ctor(p, s.other)
    return f"new {e}Service({args})"


def test_file(p: Project, pkg: str, cls: str, helper: str, tests: list[tuple[str, list[str]]]) -> str:
    methods = "".join(f"""
    @Test
    void {name}() {{
{''.join('        ' + line + chr(10) for line in lines)}    }}
""" for name, lines in tests)
    body = f"""
class {cls} {{
{helper}{methods}}}
"""
    return java_file(p, pkg, cls, body, test=True, extra_imports=(
        "org.junit.jupiter.api.Test", "static org.junit.jupiter.api.Assertions.*"))


def render_service_test(p: Project, s: Service) -> str:
    e = s.entity
    helper = f"""    private {e}Service newService() {{
        return {service_ctor(p, e)};
    }}
"""
    reg = f'service.register("t1", "First", {s.sample_amount}, {s.sample_quantity});'
    tests = [
        ("registersItems", [f"{e}Service service = newService();", reg,
                            'service.register("t2", "Second", 800, 1);', "assertEquals(2, service.count());"]),
        (f"computes{cap(s.calc.removeprefix('calculate'))}", [f"{e}Service service = newService();", reg,
                                                               f"assertTrue(service.{s.calc}() >= 0);"]),
        (f"checks{cap(re.sub('^(is|has|needs)', '', s.check))}", [
            f"{e}Service service = newService();", reg, f'service.{s.check}("t1");',
            f'assertFalse(service.{s.check}("missing"));']),
    ]
    if s.other:
        tests.append(("combinesTotals", [f"{e}Service service = newService();", reg,
                                         f"assertTrue(service.combinedWith{s.other}() >= 0);"]))
    for name, lines in s.tests:
        tests.append((name, [f"{e}Service service = newService();", reg.replace("First", "first")] + lines))
    return test_file(p, "service", f"{e}ServiceTest", helper, tests)


def render_repo_test(p: Project, e: str) -> str:
    return test_file(p, "repo", f"{e}RepositoryTest", "", [
        ("savesAndFinds", [f"{e}Repository repository = new {e}Repository();",
                           f'repository.save(new {e}("r1", "Stored", 500, 1));',
                           'assertTrue(repository.findById("r1").isPresent());']),
        ("deletes", [f"{e}Repository repository = new {e}Repository();",
                     f'repository.save(new {e}("r1", "Stored", 500, 1));',
                     'assertTrue(repository.delete("r1"));', "assertEquals(0, repository.count());"]),
    ])


def render_entity_test(p: Project, e: str) -> str:
    return test_file(p, "model", f"{e}Test", "", [
        ("validWhenFieldsSet", [f'assertTrue(new {e}("e1", "Valid", 100, 2).isValid());']),
        ("lineTotalMultipliesAmount", [f'assertTrue(new {e}("e1", "Valid", 100, 2).lineTotal() >= 0);']),
    ])


def render_money_test(p: Project) -> str:
    return test_file(p, "util", "MoneyMathTest", "", [
        ("appliesRate", ["assertTrue(MoneyMath.applyRate(10_000, 250) >= 10_000);"]),
        ("roundsDown", ["assertEquals(1200, MoneyMath.roundDown(1234, 100));"]),
        ("percentOf", ["assertEquals(50, MoneyMath.percentOf(1000, 5));"]),
    ] + p.hub_tests)


def render_validation_test(p: Project) -> str:
    return test_file(p, "util", "ValidationTest", "", [
        ("acceptsText", ['assertNotNull(Validation.requireNonBlank("ok", "name"));']),
        ("rejectsBlank", ['assertThrows(IllegalArgumentException.class, () -> Validation.requireNonBlank(" ", "name"));']),
    ])


def render_facade_test(p: Project) -> str:
    args = ", ".join(service_ctor(p, e) for e in p.facade_uses)
    return test_file(p, "app", f"{p.facade}Test", f"""    private {p.facade} newFacade() {{
        return new {p.facade}({args});
    }}
""", [("startsEmpty", ["assertEquals(0, newFacade().grandTotal());"]),
      ("summarises", ["assertTrue(newFacade().summary().startsWith(\"%s\"));" % p.domain]),
      ("readyForUnknownIsFalse", ['assertFalse(newFacade().readyFor("none"));'])])


def render_unrelated_test(p: Project, name: str) -> str:
    return test_file(p, "extra", f"{name}Test", "", [
        ("totalsFields", [f"assertTrue(new {name}().total() > 0);"]),
        ("describes", [f'assertTrue(new {name}().describe().startsWith("{name}"));']),
    ])


def render_pom(p: Project) -> str:
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <groupId>{p.base}</groupId>
    <artifactId>{p.name}</artifactId>
    <version>1.0.0-SNAPSHOT</version>

    <properties>
        <maven.compiler.release>21</maven.compiler.release>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <junit.version>{p.junit_version}</junit.version>
    </properties>

    <dependencies>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>${{junit.version}}</version>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <version>{p.surefire_version}</version>
            </plugin>
        </plugins>
    </build>
</project>
"""


def render_readme(p: Project) -> str:
    notes = "".join(f"- {n}\n" for n in p.readme_notes)
    return f"""# {p.name}

A small {p.domain} project generated for the TestPilot evaluation dataset (synthetic code).

Build and test: `mvn test`

## Modules

{''.join(f'- `{e}Service`: {p.services[e].calc}, {p.services[e].check}' + chr(10) for e in p.services)}
## Notes

{notes or '- None yet.' + chr(10)}"""


def render_all(p: Project) -> dict[str, str]:
    main = f"src/main/java/{p.base.replace('.', '/')}"
    test = f"src/test/java/{p.base.replace('.', '/')}"
    files = {"pom.xml": render_pom(p), "README.md": render_readme(p)}
    for e, ent in p.entities.items():
        files[f"{main}/model/{e}.java"] = render_entity(p, ent)
        files[f"{main}/repo/{e}Repository.java"] = render_repository(p, e)
        files[f"{main}/service/{e}Service.java"] = render_service(p, p.services[e])
        files[f"{test}/service/{e}ServiceTest.java"] = render_service_test(p, p.services[e])
    for e in p.repo_tests:
        files[f"{test}/repo/{e}RepositoryTest.java"] = render_repo_test(p, e)
    for e in p.entity_tests:
        files[f"{test}/model/{e}Test.java"] = render_entity_test(p, e)
    files[f"{main}/util/MoneyMath.java"] = render_money(p)
    files[f"{main}/util/Validation.java"] = render_validation(p)
    files[f"{test}/util/MoneyMathTest.java"] = render_money_test(p)
    files[f"{test}/util/ValidationTest.java"] = render_validation_test(p)
    files[f"{main}/app/{p.facade}.java"] = render_facade(p)
    files[f"{test}/app/{p.facade}Test.java"] = render_facade_test(p)
    for r, (limit, _) in p.rules.items():
        files[f"{main}/rules/{r}.java"] = render_rule(p, r, limit)
    for u, (fields, has_test) in p.unrelated.items():
        files[f"{main}/extra/{u}.java"] = render_unrelated(p, u, fields)
        if has_test:
            files[f"{test}/extra/{u}Test.java"] = render_unrelated_test(p, u)
    return files


# --------------------------------------------------------------------------- changes


def pick_service(p: Project, rnd: random.Random) -> Service:
    return p.services[rnd.choice(list(p.services))]


def modify_method(p: Project, rnd: random.Random) -> str:
    s = pick_service(p, rnd)
    options = ["min", "active", "extra", "filter"]
    kind = rnd.choice(options)
    if kind == "min":
        s.check_min = rnd.choice([v for v in (1, 2, 3, 4, 5) if v != s.check_min])
        return f"{s.entity}Service.{s.check}: minimum quantity changed to {s.check_min}"
    if kind == "active":
        s.check_active = not s.check_active
        return f"{s.entity}Service.{s.check}: {'now' if s.check_active else 'no longer'} requires an active record"
    if kind == "filter":
        unused = [f for f in FILTERS if f not in s.filters]
        if unused and (not s.filters or rnd.random() < 0.7):
            s.filters.append(rnd.choice(unused))
            return f"{s.entity}Service.{s.calc}: skips more records in the total"
        if s.filters:
            s.filters.pop(rnd.randrange(len(s.filters)))
            return f"{s.entity}Service.{s.calc}: removed a filter from the total"
    cap_value = rnd.choice([1_000_000, 2_500_000, 9_000_000])
    line = f"if (total > {cap_value}L) {{\n            total = {cap_value}L;\n        }}"
    existing = [x for x in s.extras if x.startswith("if (total >")]
    if existing:
        s.extras.remove(existing[0])
        return f"{s.entity}Service.{s.calc}: removed the upper limit"
    s.extras.append(line)
    return f"{s.entity}Service.{s.calc}: totals now capped at {cap_value}"


def expand_module(p: Project, rnd: random.Random) -> str:
    candidates = [(s, m) for s in p.services.values() for m in EXTRA_METHODS if m not in s.extra_methods]
    s, m = rnd.choice(candidates)
    s.extra_methods.append(m)
    with_test = rnd.random() < 0.5
    if with_test:
        s.tests.append(EXTRA_METHOD_TESTS[m])
    return f"{s.entity}Service: new method {m}()" + (" with a test" if with_test else "")


def new_unrelated(p: Project, rnd: random.Random) -> str:
    name = rnd.choice([w for w in UNRELATED_WORDS if w not in p.unrelated] or ["Extra%d" % len(p.unrelated)])
    fields = rnd.sample(["retries", "batchSize", "timeoutSeconds", "pageSize", "maxRows", "threshold",
                         "version", "priority"], rnd.randint(2, 4))
    with_test = rnd.random() < 0.35
    p.unrelated[name] = (fields, with_test)
    return f"new class extra.{name} with {len(fields)} new variables, not used yet" + (" (own test)" if with_test else "")


def new_wired(p: Project, rnd: random.Random) -> str:
    name = rnd.choice([w for w in RULE_WORDS if w not in p.rules] or ["Rule%d" % len(p.rules)])
    s = pick_service(p, rnd)
    limit = rnd.choice([3_000_000, 7_500_000, 12_000_000])
    p.rules[name] = (limit, s.entity)
    s.extras.append(f"total = new {name}().adjust(total);")
    return f"new class rules.{name}, used by {s.entity}Service.{s.calc}"


def dependent_module(p: Project, rnd: random.Random) -> str:
    kind = rnd.choice(["money", "money", "round", "validation"])
    if kind == "money":
        p.money_variant = rnd.choice([v for v in range(len(MONEY_VARIANTS)) if v != p.money_variant])
        users = [s.entity for s in p.services.values() if any("applyRate" in x for x in s.extras)
                 or "totalWithRate" in s.extra_methods]
        return f"MoneyMath.applyRate changed (used by {len(users)} services)"
    if kind == "round":
        p.round_variant = rnd.choice([v for v in range(len(ROUND_VARIANTS)) if v != p.round_variant])
        return "MoneyMath.roundDown changed"
    p.validation_variant = rnd.choice([v for v in range(len(VALIDATION_VARIANTS)) if v != p.validation_variant])
    return "Validation.requireNonBlank changed"


def modify_model(p: Project, rnd: random.Random) -> str:
    e = p.entities[rnd.choice(list(p.entities))]
    kind = rnd.choice(["valid", "total", "field"])
    if kind == "valid":
        e.valid_variant = rnd.choice([v for v in range(len(VALID_VARIANTS)) if v != e.valid_variant])
        return f"{e.name}.isValid changed"
    if kind == "total":
        e.total_variant = rnd.choice([v for v in range(len(TOTAL_VARIANTS)) if v != e.total_variant])
        return f"{e.name}.lineTotal changed"
    options = [("String", "category", '"general"'), ("String", "notes", '""'), ("int", "priority", "0"),
               ("boolean", "archived", "false"), ("String", "region", '"default"')]
    free = [o for o in options if o[1] not in [f[1] for f in e.extra_fields]]
    e.extra_fields.append(rnd.choice(free))
    return f"{e.name}: new field {e.extra_fields[-1][1]}"


def signature_change(p: Project, rnd: random.Random) -> str:
    s = pick_service(p, rnd)
    if rnd.random() < 0.5:
        old = s.calc
        s.calc = s.calc + rnd.choice(["Cents", "InCents", "Amount"]) if not s.calc.endswith(("Cents", "Amount")) \
            else s.calc.removesuffix("InCents").removesuffix("Cents").removesuffix("Amount")
        return f"renamed {s.entity}Service.{old} to {s.calc} and updated callers"
    old = s.check
    s.check = s.check + "Now" if not s.check.endswith("Now") else s.check.removesuffix("Now")
    return f"renamed {s.entity}Service.{old} to {s.check} and updated callers"


def test_only(p: Project, rnd: random.Random) -> str:
    kind = rnd.choice(["values", "add", "hub"])
    s = pick_service(p, rnd)
    if kind == "values":
        s.sample_amount = rnd.choice([v for v in (500, 800, 1200, 2500, 4999) if v != s.sample_amount])
        s.sample_quantity = rnd.choice([v for v in (1, 2, 3, 4, 6) if v != s.sample_quantity])
        return f"{s.entity}ServiceTest: different sample values"
    if kind == "add":
        n = len(s.tests)
        s.tests.append((f"registersMore{n}", [f'service.register("m{n}", "More", 300, 1);',
                                               "assertTrue(service.count() >= 2);"]))
        return f"{s.entity}ServiceTest: new test registersMore{n}"
    n = len(p.hub_tests)
    p.hub_tests.append((f"appliesZeroRate{n}", ["assertEquals(1000, MoneyMath.applyRate(1000, 0));"]))
    return "MoneyMathTest: new test for a zero rate"


def build_change(p: Project, rnd: random.Random) -> str:
    if rnd.random() < 0.5:
        p.surefire_version = {"3.5.2": "3.5.3", "3.5.3": "3.5.4", "3.5.4": "3.5.2"}[p.surefire_version]
        return f"pom.xml: Surefire {p.surefire_version}"
    p.junit_version = {"6.1.3": "6.1.2", "6.1.2": "6.1.3"}[p.junit_version]
    return f"pom.xml: JUnit {p.junit_version}"


def docs_only(p: Project, rnd: random.Random) -> str:
    if rnd.random() < 0.5:
        p.readme_notes.append(rnd.choice(["Totals are reported in cents.", "Run `mvn test` before pushing.",
                                          "Owners: back-office team.", "Release notes live in the wiki."]))
        return "README.md updated"
    s = pick_service(p, rnd)
    s.doc = rnd.choice([d for d in DOC_LINES if d != s.doc])
    return f"{s.entity}Service: comment changed"


def refactor(p: Project, rnd: random.Random) -> str:
    candidates = [s for s in p.services.values() if not s.refactored]
    s = rnd.choice(candidates)
    s.refactored = True
    return f"{s.entity}Service.{s.calc}: loop extracted into sumLineTotals()"


def multi_module(p: Project, rnd: random.Random) -> str:
    first = modify_method(p, rnd)
    second = rnd.choice([modify_method, modify_model, expand_module])(p, rnd)
    return f"{first}; {second}"


CHANGES = {"MODIFY_METHOD": modify_method, "EXPAND_MODULE": expand_module, "NEW_UNRELATED_CODE": new_unrelated,
           "NEW_CODE_WIRED": new_wired, "DEPENDENT_MODULE": dependent_module, "MODIFY_MODEL": modify_model,
           "SIGNATURE_CHANGE": signature_change, "TEST_ONLY": test_only, "BUILD_CHANGE": build_change,
           "DOCS_ONLY": docs_only, "MULTI_MODULE": multi_module, "REFACTOR": refactor}

COMMIT_VERBS = {"MODIFY_METHOD": "Adjust", "EXPAND_MODULE": "Add", "NEW_UNRELATED_CODE": "Introduce",
                "NEW_CODE_WIRED": "Introduce", "DEPENDENT_MODULE": "Change", "MODIFY_MODEL": "Update",
                "SIGNATURE_CHANGE": "Rename", "TEST_ONLY": "Test", "BUILD_CHANGE": "Build",
                "DOCS_ONLY": "Docs", "MULTI_MODULE": "Update", "REFACTOR": "Refactor"}


# --------------------------------------------------------------------------- git


def run_git(repo: Path, *args: str, env: dict | None = None) -> str:
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, text=True,
                          env={**os.environ, **(env or {})}).stdout


def write_tree(repo: Path, files: dict[str, str]) -> None:
    for path in run_git(repo, "ls-files").splitlines():
        if path not in files:
            (repo / path).unlink()
    for path, content in files.items():
        target = repo / path
        target.parent.mkdir(parents=True, exist_ok=True)
        if not target.exists() or target.read_text(encoding="utf-8") != content:
            target.write_text(content, encoding="utf-8")


def commit(repo: Path, message: str, when: datetime, author: tuple[str, str]) -> str:
    stamp = when.isoformat()
    env = {"GIT_AUTHOR_NAME": author[0], "GIT_AUTHOR_EMAIL": author[1], "GIT_AUTHOR_DATE": stamp,
           "GIT_COMMITTER_NAME": author[0], "GIT_COMMITTER_EMAIL": author[1], "GIT_COMMITTER_DATE": stamp}
    run_git(repo, "add", "-A")
    run_git(repo, "commit", "-q", "--allow-empty", "-m", message, env=env)
    return run_git(repo, "rev-parse", "HEAD").strip()


def push_event(full_name: str, before: str, after: str, commits: list[dict], pusher: tuple[str, str]) -> dict:
    """A push event payload shaped like the one GitHub delivers (the fields TestPilot reads)."""
    return {
        "ref": "refs/heads/main", "before": before, "after": after, "created": False, "deleted": False,
        "forced": False, "compare": f"https://github.com/{full_name}/compare/{before[:12]}...{after[:12]}",
        "repository": {"full_name": full_name, "name": full_name.split("/")[1],
                       "html_url": f"https://github.com/{full_name}", "default_branch": "main"},
        "pusher": {"name": pusher[0].split()[0].lower(), "email": pusher[1]},
        "head_commit": commits[-1], "commits": commits,
    }


def commit_payload(repo: Path, sha: str) -> dict:
    fmt = "%H%x1f%s%x1f%aI%x1f%an%x1f%ae"
    h, msg, date, name, email = run_git(repo, "show", "-s", f"--format={fmt}", sha).strip().split("\x1f")
    status = run_git(repo, "diff-tree", "--no-commit-id", "--name-status", "-r", sha)
    added, removed, modified = [], [], []
    for line in status.splitlines():
        code, path = line.split("\t", 1)
        {"A": added, "D": removed}.get(code[0], modified).append(path)
    return {"id": h, "message": msg, "timestamp": date, "author": {"name": name, "email": email},
            "added": added, "removed": removed, "modified": modified}


def generate_project(name: str, domain: str, base: str, seed: int, work: Path, out: Path) -> int:
    p, rnd = new_project(name, domain, base, seed)
    repo = work / name
    if repo.exists():
        shutil.rmtree(repo)
    repo.mkdir(parents=True)
    run_git(repo, "init", "-q", "-b", "main")
    full_name = f"{SYNTHETIC_OWNER}/{name}"
    when = datetime(2026, 3, 2, 9, 0, tzinfo=timezone(timedelta(hours=5, minutes=30))) + timedelta(days=seed % 7)
    authors = rnd.sample(AUTHORS, 3)
    write_tree(repo, render_all(p))
    head = commit(repo, f"Initial {domain} project", when, authors[0])
    rows = []
    kinds, weights = zip(*CHANGE_WEIGHTS.items())
    for n in range(1, UPDATES_PER_PROJECT + 1):
        before = head
        kind = rnd.choices(kinds, weights)[0]
        if kind == "REFACTOR" and all(s.refactored for s in p.services.values()):
            kind = "MODIFY_METHOD"
        pushed = []
        descriptions = []
        for _ in range(2 if rnd.random() < 0.15 else 1):
            when += timedelta(hours=rnd.randint(2, 40), minutes=rnd.randint(0, 59))
            description = CHANGES[kind](p, rnd)
            descriptions.append(description)
            write_tree(repo, render_all(p))
            head = commit(repo, f"{COMMIT_VERBS[kind]}: {description}", when, rnd.choice(authors))
            pushed.append(commit_payload(repo, head))
        event = push_event(full_name, before, head, pushed, authors[0])
        record = action.build_record(repo, before, head, full_name, "main", event)
        rows.append({"id": f"{name}-{n:03d}", "synthetic": True, "domain": domain, "project": name,
                     "changeType": kind, "description": "; ".join(descriptions), "commits": len(pushed),
                     "record": record})
    out.mkdir(parents=True, exist_ok=True)
    with gzip.open(out / f"{name}.jsonl.gz", "wt", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, sort_keys=True) + "\n")
    return len(rows)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--work", type=Path, default=ROOT / "work")
    ap.add_argument("--out", type=Path, default=ROOT / "data")
    ap.add_argument("--only", nargs="*", help="project names")
    args = ap.parse_args()
    total = 0
    for name, domain, base, seed in PROJECTS:
        if args.only and name not in args.only:
            continue
        n = generate_project(name, domain, base, seed, args.work, args.out)
        total += n
        print(f"{name:14s} {domain:11s} {n} updates")
    print(f"total: {total} update records")


if __name__ == "__main__":
    main()

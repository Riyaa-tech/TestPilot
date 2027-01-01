# Oracle review (done before TestPilot saw any scenario)

The oracle (`oracle.py`) measures which test classes each scenario really affects, with JaCoCo line
coverage of the old and the new version (rules C1-C6 in `oracle.py`). I reviewed it by hand on two
full 20-operation cycles of one project (TP-ECOM-01-001 to -040), reading each diff next to the
impacted set. This file records that review. It was written and committed before the replay.

## Verdicts

| Scenario | Operation | Expected class | Oracle: impacted tests | Rule | Review |
|---|---|---|---|---|---|
| TP-ECOM-01-001 | new_project_initialization | FULL | all 1 tests | C4 build file | Correct: the only test. |
| TP-ECOM-01-002 | add_new_module | TARGETED | OrderServiceTest | C1-C3 coverage | Correct: new module, only its own test executes it. |
| TP-ECOM-01-003 | expand_existing_module | TARGETED | SellerServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-004 | modify_existing_method | TARGETED | ReviewServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-005 | rename_symbol | TARGETED | WishlistServiceTest | C1-C3 coverage | Correct: ModuleFacade also changed, but no test executes it. |
| TP-ECOM-01-006 | extract_shared_component | WIDE | CartServiceTest, ProductServiceTest, WishlistServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-007 | change_shared_model | WIDE | CartServiceTest, ProductServiceTest, DomainRecordMapperTest, OrderServiceTest, ReviewServiceTest, SellerServiceTest, WishlistServiceTest | C1-C3 coverage | Correct: every service builds records through DomainRecordMapper. |
| TP-ECOM-01-008 | add_new_variable | TARGETED | CartServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-009 | change_method_signature | WIDE | ModuleControllerTest | C1-C3 coverage | Correct: only ModuleController calls handle(); PaymentServiceTest never does. Narrower than the expected WIDE. |
| TP-ECOM-01-010 | add_dependency | WIDE | all 11 tests | C4 build file | Correct. |
| TP-ECOM-01-011 | remove_dependency | WIDE | all 11 tests | C4 build file | Correct. |
| TP-ECOM-01-012 | change_configuration | WIDE | all 12 tests | C4 build file | Correct. |
| TP-ECOM-01-013 | add_or_modify_test_only | TEST_ONLY | SellerServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-014 | documentation_only | NONE | (none) | C1-C3 coverage | Correct. |
| TP-ECOM-01-015 | comment_or_format_only | NONE | (none) | C1-C3 coverage | Correct. |
| TP-ECOM-01-016 | bug_fix_with_regression_test | TARGETED | AuthServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-017 | cross_module_feature | WIDE | CartServiceTest, ProductServiceTest, OrderServiceTest, WishlistServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-018 | delete_class_or_method | WIDE | ModuleControllerTest, CartServiceTest, ProductServiceTest | C6 old coverage (new version does not compile) | Was empty before rule C6 (new version does not compile). Fixed by C6 (see -038). |
| TP-ECOM-01-019 | add_database_migration | WIDE | DomainRepositoryTest | C1-C3 coverage | Correct: the migration SQL is named by no test; DomainRepositoryTest changed itself. |
| TP-ECOM-01-020 | security_sensitive_change | FULL | SecurityConfigurationTest | C1-C3 coverage | Correct by coverage; the expected FULL is a policy expectation, not a dependency fact. |
| TP-ECOM-01-021 | new_project_initialization | FULL | (none) | C1-C3 coverage | Correct: the scenario only adds an untested method (onboardingCheck21); nothing executes it. |
| TP-ECOM-01-022 | add_new_module | TARGETED | OrderServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-023 | expand_existing_module | TARGETED | SellerServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-024 | modify_existing_method | TARGETED | ReviewServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-025 | rename_symbol | TARGETED | WishlistServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-026 | extract_shared_component | WIDE | CartServiceTest, ProductServiceTest, WishlistServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-027 | change_shared_model | WIDE | AuthServiceTest, CartServiceTest, ProductServiceTest, DomainRecordMapperTest, OrderServiceTest, PaymentServiceTest, ReviewServiceTest, SellerServiceTest, WishlistServiceTest | C1-C3 coverage | Correct (more services exist by now). |
| TP-ECOM-01-028 | add_new_variable | TARGETED | ModuleControllerTest, CartServiceTest, ProductServiceTest | C1-C3 coverage | Correct and transitive: ProductService.crossTotal17 calls CartService.total; ModuleController builds a CartService (field initializer runs). |
| TP-ECOM-01-029 | change_method_signature | WIDE | ModuleControllerTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-030 | add_dependency | WIDE | all 14 tests | C4 build file | Correct. |
| TP-ECOM-01-031 | remove_dependency | WIDE | all 14 tests | C4 build file | Correct. |
| TP-ECOM-01-032 | change_configuration | WIDE | all 14 tests | C4 build file | Correct. |
| TP-ECOM-01-033 | add_or_modify_test_only | TEST_ONLY | SellerServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-034 | documentation_only | NONE | (none) | C1-C3 coverage | Correct. |
| TP-ECOM-01-035 | comment_or_format_only | NONE | (none) | C1-C3 coverage | Correct. |
| TP-ECOM-01-036 | bug_fix_with_regression_test | TARGETED | AuthServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-037 | cross_module_feature | WIDE | CartServiceTest, ProductServiceTest, OrderServiceTest, WishlistServiceTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-038 | delete_class_or_method | WIDE | ModuleControllerTest, CartServiceTest, ProductServiceTest | C6 old coverage (new version does not compile) | Correct after C6: tests that used the removed CartService / ModuleController. |
| TP-ECOM-01-039 | add_database_migration | WIDE | DomainRepositoryTest | C1-C3 coverage | Correct. |
| TP-ECOM-01-040 | security_sensitive_change | FULL | SecurityConfigurationTest | C1-C3 coverage | Correct. |

## Conclusions

- Coverage finds direct, shared-model and transitive impact (e.g. -007, -028) without relying on file names.
- One defect found and fixed before the replay: versions that do not compile (the 19 delete scenarios) had an
  empty impacted set. Rule C6 now uses the old version's coverage for tests that still exist.
- The oracle is often narrower than the dataset's expected class (signature change, migration, security).
  That is a real difference between 'what the code affects' and 'what the dataset expects'; both comparisons
  are reported separately, and neither is adjusted to the other.
- Known limits: C4 (any pom.xml change = all tests) and C5 (resources) are rules, not measurements.
  JaCoCo runs without resources on the classpath, so ApplicationConfigurationTest fails inside the
  oracle run (its coverage is still recorded; Maven runs it normally and it passes).

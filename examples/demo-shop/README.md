# demo-shop

A small Java project for demonstrating TestPilot with live coding and real GitHub pushes.

1. Create a new GitHub repository and push this folder to it.
2. In TestPilot, add a project for that repository, open its **Setup** tab and click
   **Install workflow** (TestPilot commits `.github/workflows/testpilot.yml`; no secrets needed).
3. Change some code, push, and watch the run: only the selected tests run. Try:
   - `TaxRules.taxOn`: selects `TaxRulesTest`, `PriceCalculatorTest`, `CheckoutServiceTest`
   - `InventoryService.reserve`: selects `InventoryServiceTest`, `CheckoutServiceTest`
   - `Money.format`: selects `MoneyTest`
   - a comment or README change: no tests run
   - `pom.xml`: the full suite runs

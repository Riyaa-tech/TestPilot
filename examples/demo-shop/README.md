# demo-shop

A small Java project for demonstrating TestPilot with live coding and real GitHub pushes.

1. Create a new GitHub repository and push this folder to it (including `.github/workflows/tests.yml`).
2. In TestPilot, add a project for that repository and copy its token.
3. In the repository's settings: add the secret `TESTPILOT_TOKEN` (the token) and the variable
   `TESTPILOT_URL` (TestPilot's public address).
4. Change some code, push, and watch the run: only the selected tests run. Try:
   - `TaxRules.taxOn`: selects `TaxRulesTest`, `PriceCalculatorTest`, `CheckoutServiceTest`
   - `InventoryService.reserve`: selects `InventoryServiceTest`, `CheckoutServiceTest`
   - `Money.format`: selects `MoneyTest`
   - a comment or README change: no tests run
   - `pom.xml`: the full suite runs

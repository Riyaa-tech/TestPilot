-- M14: policy P in shadow mode. The trained model (ML service) scores each change's test
-- classes; the answer is recorded next to the other shadow selectors and scored the same way
-- against the real full run. It never decides which tests run (live answer: always FULL).

-- The analyzer's compact change summary (the model's change inputs, same fields as the research
-- pipeline's batch output) and the test classes found in the head commit. NULL for analyses
-- stored before M14.
ALTER TABLE change_analyses ADD COLUMN change_summary JSONB;
ALTER TABLE change_analyses ADD COLUMN test_class_names TEXT[];

-- Per-selector extra information. For P_shadow: model version, decision, reason, and each test
-- class's failure probability and reasons, e.g.
-- {"modelVersion":"p-tcpci-v1","decision":"SELECTIVE","reason":"risk budget",
--  "tests":[{"test":"com.bank.InterestTest","probability":0.31,"selected":true,
--            "reasons":["reaches changed code (distance 1)"]}]}
ALTER TABLE shadow_selections ADD COLUMN details JSONB;

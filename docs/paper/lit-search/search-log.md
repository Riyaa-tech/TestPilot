# Search log

Protocol frozen at commit 37e6352 before any record was retrieved.

## Retrieval 2026-12-29 13:16 UTC (OpenAlex)

- S1: 384 records; query `("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation") AND ("machine learning" OR "predictive" OR "prediction" OR "learning-based" OR "reinforcement learning" OR "history-based" OR "continuous integration") AND ("calibration" OR "calibrated" OR "confidence" OR "uncertainty" OR "conformal" OR "fallback" OR "safe" OR "safety" OR "risk" OR "threshold")`
- S2: 158 records; query `("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation") AND ("machine learning" OR "predictive" OR "prediction" OR "learning-based" OR "reinforcement learning" OR "deep learning") AND ("continuous integration" OR "CI pipeline" OR "CI build" OR "CI environment")`
- S3: 15 records; query `("RTPTorrent" OR "TCP-CI")`
- merged and de-duplicated: **516** studies (74 without an abstract in OpenAlex)

Paging: page-number paging (cursor paging needs an API key; protocol §9, deviation 2). Each string's unique records equal OpenAlex's reported count.

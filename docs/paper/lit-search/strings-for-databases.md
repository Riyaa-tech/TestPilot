# Search strings for databases that need institutional access

Same logic as protocol §3. Run each string, export **all** results (CSV or BibTeX with abstracts), and note the date and the count in `search-log.md`. Do not add filters other than those written here.

## IEEE Xplore (Command Search, "All Metadata" for title/abstract fields)

S1:
```
("Document Title":"test selection" OR "Abstract":"test selection" OR "Document Title":"test case selection" OR "Abstract":"test case selection" OR "Document Title":"regression test selection" OR "Abstract":"regression test selection" OR "Document Title":"test prioritization" OR "Abstract":"test prioritization" OR "Document Title":"test case prioritization" OR "Abstract":"test case prioritization" OR "Abstract":"test prioritisation" OR "Abstract":"test case prioritisation") AND ("Abstract":"machine learning" OR "Abstract":predictive OR "Abstract":prediction OR "Abstract":"learning-based" OR "Abstract":"reinforcement learning" OR "Abstract":"history-based" OR "Abstract":"continuous integration") AND ("Abstract":calibration OR "Abstract":calibrated OR "Abstract":confidence OR "Abstract":uncertainty OR "Abstract":conformal OR "Abstract":fallback OR "Abstract":safe OR "Abstract":safety OR "Abstract":risk OR "Abstract":threshold)
```
S2: replace the third group with
```
("Abstract":"continuous integration" OR "Abstract":"CI pipeline" OR "Abstract":"CI build" OR "Abstract":"CI environment")
```
and the second group with `("Abstract":"machine learning" OR "Abstract":predictive OR "Abstract":prediction OR "Abstract":"learning-based" OR "Abstract":"reinforcement learning" OR "Abstract":"deep learning")`.

S3: `("All Metadata":"RTPTorrent" OR "All Metadata":"TCP-CI")`

## ACM Digital Library (Advanced search, "Title" and "Abstract" fields; search "The ACM Full-Text Collection")

S1:
```
[[Title: "test selection"] OR [Abstract: "test selection"] OR [Title: "test case selection"] OR [Abstract: "test case selection"] OR [Title: "regression test selection"] OR [Abstract: "regression test selection"] OR [Title: "test prioritization"] OR [Abstract: "test prioritization"] OR [Title: "test case prioritization"] OR [Abstract: "test case prioritization"]] AND [[Abstract: "machine learning"] OR [Abstract: predictive] OR [Abstract: prediction] OR [Abstract: "learning-based"] OR [Abstract: "reinforcement learning"] OR [Abstract: "history-based"] OR [Abstract: "continuous integration"]] AND [[Abstract: calibration] OR [Abstract: calibrated] OR [Abstract: confidence] OR [Abstract: uncertainty] OR [Abstract: conformal] OR [Abstract: fallback] OR [Abstract: safe] OR [Abstract: safety] OR [Abstract: risk] OR [Abstract: threshold]]
```
S2 and S3: same substitutions as for IEEE.

## Scopus (Advanced search)

S1:
```
TITLE-ABS("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation") AND TITLE-ABS("machine learning" OR predictive OR prediction OR "learning-based" OR "reinforcement learning" OR "history-based" OR "continuous integration") AND TITLE-ABS(calibration OR calibrated OR confidence OR uncertainty OR conformal OR fallback OR safe OR safety OR risk OR threshold)
```
S2:
```
TITLE-ABS("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation") AND TITLE-ABS("machine learning" OR predictive OR prediction OR "learning-based" OR "reinforcement learning" OR "deep learning") AND TITLE-ABS("continuous integration" OR "CI pipeline" OR "CI build" OR "CI environment")
```
S3: `TITLE-ABS-KEY("RTPTorrent" OR "TCP-CI")`

Note: Scopus and ACM treat single words with stemming differently; record the exact string used if the interface changes it.

#!/usr/bin/env bash
# Exports the trial data from the running TestPilot database to CSV files.
#
#   trial/export.sh results/trial/commons-csv
#
# Writes trial_runs.csv (one row per workflow run) and trial_shadow.csv (one row per run and
# shadow selector), then prints a summary (trial/summarize.py). Run it from the repository root,
# where docker-compose.yml is. Only TestPilot's own records are exported: no source code, no logs.
set -euo pipefail

out="${1:?usage: trial/export.sh OUTPUT_DIR}"
mkdir -p "$out"
for view in trial_runs trial_shadow; do
  docker compose exec -T postgres sh -c \
    "psql -X -q -U \"\$POSTGRES_USER\" -d testpilot -c \"\\copy (SELECT * FROM $view ORDER BY selection_id) TO STDOUT WITH CSV HEADER\"" \
    > "$out/$view.csv"
  echo "wrote $out/$view.csv ($(($(wc -l < "$out/$view.csv") - 1)) rows)"
done
python3 "$(dirname "$0")/summarize.py" "$out" | tee "$out/summary.md"

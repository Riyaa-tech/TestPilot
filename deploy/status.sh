#!/usr/bin/env bash
# Runs ON THE SERVER. Shows the real resource use of TestPilot and the VM, read-only.
# Compare with Oracle's idle rule (docs/18 §1): CPU p95, network and memory over 7 days.
# The OCI console's instance Metrics page shows the same over time.
set -euo pipefail
cd "$(dirname "$0")"
TESTPILOT_TAG="$(cat .deployed-tag 2>/dev/null || echo unknown)"
export TESTPILOT_TAG
compose=(docker compose -f docker-compose.prod.yml)

echo "== deployed version: $TESTPILOT_TAG    uptime: $(uptime -p)"
echo "== load average (1, 5, 15 min) on $(nproc) CPUs: $(cut -d' ' -f1-3 /proc/loadavg)"
echo "== memory"
free -h | sed -n 1,2p
awk '/MemTotal/{t=$2}/MemAvailable/{a=$2}END{printf "in use: %.0f%% of %.1f GB\n",(t-a)*100/t,t/1048576}' /proc/meminfo
echo "== disk"
df -h / | tail -1
echo "== containers"
"${compose[@]}" ps --format 'table {{.Service}}\t{{.Status}}'
docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}\t{{.NetIO}}'
echo "== backend readiness"
"${compose[@]}" exec -T backend wget -qO- http://localhost:8080/actuator/health/readiness || echo "NOT READY"
echo
echo "== latest backup: $(ls -1t backups/*.sql.gz 2>/dev/null | head -1 || echo none)"

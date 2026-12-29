#!/usr/bin/env bash
# Runs ON THE SERVER. Writes a compressed database dump to ./backups and keeps the last 14.
# Example cron line (daily at 03:17):  17 3 * * * /opt/testpilot/backup.sh
# Restore: gunzip -c backups/<file>.sql.gz | docker compose -f docker-compose.prod.yml \
#            exec -T postgres psql -U "$DB_USER" testpilot
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p backups
user="$(grep -E '^DB_USER=' .env | cut -d= -f2)"
file="backups/testpilot-$(date -u +%Y%m%dT%H%M%SZ).sql.gz"
TESTPILOT_TAG="$(cat .deployed-tag)" docker compose -f docker-compose.prod.yml exec -T postgres \
  pg_dump -U "$user" testpilot | gzip > "$file"
ls -1t backups/*.sql.gz | tail -n +15 | xargs -r rm --
echo "wrote $file"

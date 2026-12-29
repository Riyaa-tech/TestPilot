#!/usr/bin/env bash
# Runs ON THE SERVER, in the folder with docker-compose.prod.yml, .env and Caddyfile.
#   ./deploy.sh <tag>            deploy a version (git sha); also used for rollback
# The GitHub Actions deploy job runs it over SSH and passes a short-lived registry token on
# stdin (only needed while the images are private). Database migrations run automatically
# when the backend starts (Flyway); the backend reports ready only after they succeed.
set -euo pipefail
tag="${1:?usage: deploy.sh <tag>}"
cd "$(dirname "$0")"
[ -f .env ] || { echo "missing .env (copy env.example)"; exit 1; }
[ -f secrets/github-app.pem ] || { echo "missing secrets/github-app.pem"; exit 1; }
if [ "$(stat -c %u secrets/github-app.pem)" != "10001" ]; then
  echo "secrets/github-app.pem must belong to uid 10001 (the backend's user):"
  echo "  sudo chown 10001:10001 secrets/github-app.pem && sudo chmod 400 secrets/github-app.pem"
  exit 1
fi

if [ ! -t 0 ]; then
  token="$(cat)"
  if [ -n "$token" ]; then
    owner="$(grep -E '^TESTPILOT_IMAGE_OWNER=' .env | cut -d= -f2)"
    echo "$token" | docker login ghcr.io -u "$owner" --password-stdin >/dev/null
  fi
fi

export TESTPILOT_TAG="$tag"
compose=(docker compose -f docker-compose.prod.yml)
"${compose[@]}" pull
"${compose[@]}" up -d --remove-orphans
echo "$tag" > .deployed-tag

# Wait up to 3 minutes for the backend to be ready (migrations done, database reachable).
for _ in $(seq 1 36); do
  if "${compose[@]}" exec -T backend wget -qO- http://localhost:8080/actuator/health/readiness \
       2>/dev/null | grep -q '"UP"'; then
    echo "deployed $tag: backend ready"
    docker logout ghcr.io >/dev/null 2>&1 || true
    docker image prune -f >/dev/null
    exit 0
  fi
  sleep 5
done
echo "backend not ready after 3 minutes; last logs:"
"${compose[@]}" logs --tail 80 backend
exit 1

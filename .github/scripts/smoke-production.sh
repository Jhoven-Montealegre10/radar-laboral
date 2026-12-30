#!/usr/bin/env bash
set -euo pipefail

compose=(docker compose --project-name radar-production-test -f compose.yaml -f compose.production.yaml)
export RADAR_PORT=3002
export ADMIN_USERNAME=ci-prod-admin
export DEMO=true SESSION_COOKIE_SECURE=false

if DATABASE_PASSWORD='' "${compose[@]}" config --quiet >/dev/null 2>&1; then
  echo 'La configuración de producción debe exigir DATABASE_PASSWORD.' >&2
  exit 1
fi

ADMIN_PASSWORD=$(openssl rand -hex 24)
DATABASE_PASSWORD=$(openssl rand -hex 24)
export ADMIN_PASSWORD DATABASE_PASSWORD
"${compose[@]}" config --format json | jq -e '
  .services.app.environment.DEMO == "false" and
  .services.app.environment.SESSION_COOKIE_SECURE == "true" and
  .services.app.ports[0].host_ip == "127.0.0.1" and
  (.services.db.ports | not) and (.services.redis.ports | not) and
  ([.services.app.restart, .services.db.restart, .services.redis.restart] | all(. == "unless-stopped"))
'
cleanup() {
  status=$?
  if [ "$status" -ne 0 ]; then "${compose[@]}" logs app; fi
  "${compose[@]}" down -v
}
trap cleanup EXIT
"${compose[@]}" up --build -d --wait
headers=$(mktemp)
curl -fsS -D "$headers" http://127.0.0.1:3002/api/session | jq -e '.demo == false'
grep -qi '^strict-transport-security:' "$headers"
grep -qi '^set-cookie: XSRF-TOKEN=.*Secure' "$headers"
rm -f "$headers"

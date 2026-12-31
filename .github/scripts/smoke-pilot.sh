#!/usr/bin/env bash
set -euo pipefail

temp=$(mktemp -d)
export DEMO=false RADAR_PORT=3001 ADMIN_USERNAME=pilot-admin
ADMIN_PASSWORD=$(openssl rand -hex 20)
DATABASE_PASSWORD=$(openssl rand -hex 20)
REGISTRATION_INVITE=$(openssl rand -hex 20)
export ADMIN_PASSWORD DATABASE_PASSWORD REGISTRATION_INVITE
export RESUME_MODEL=radar-test RESUME_MODEL_URL=http://host.docker.internal:11435
export SPRING_MAIL_HOST=host.docker.internal SPRING_MAIL_PORT=11436
export MAIL_FROM=radar@example.invalid OBSERVABILITY_ALERT_TO=operator@example.invalid
export GREENHOUSE_BOARDS= AGENT_CONFIG= LINKEDIN_CLIENT_ID= LINKEDIN_CLIENT_SECRET=

compose=(docker compose --project-name radar-pilot)
python3 .github/scripts/ollama-fixture.py &
model_pid=$!
python3 .github/scripts/smtp-fixture.py "$temp/alert.eml" &
smtp_pid=$!
cleanup() {
  status=$?
  if [ "$status" -ne 0 ]; then "${compose[@]}" logs app >&2; fi
  "${compose[@]}" down -v
  kill "$model_pid" "$smtp_pid" 2>/dev/null || true
  rm -rf "$temp"
}
trap cleanup EXIT
"${compose[@]}" up --build -d --wait

base=http://127.0.0.1:3001
token() {
  awk '$6 == "XSRF-TOKEN" {print $7}' "$1"
}
session() {
  curl -fsS -b "$1" -c "$1" "$base/api/session"
}
login() {
  local jar=$1 username=$2 password=$3
  session "$jar" >/dev/null
  curl -fsS -b "$jar" -c "$jar" -H "X-XSRF-TOKEN: $(token "$jar")" \
    --data-urlencode "username=$username" --data-urlencode "password=$password" "$base/api/login"
  session "$jar" | jq -e --arg name "$username" '.user.username == $name'
}
json_request() {
  local method=$1 path=$2 body=$3
  curl -fsS -b "$candidate" -H "X-XSRF-TOKEN: $(token "$candidate")" -H 'Content-Type: application/json' \
    -X "$method" --data "$body" "$base$path"
}

candidate="$temp/candidate"
password=$(openssl rand -hex 20)
session "$candidate" | jq -e '.registration and (.demo | not)'
payload=$(jq -nc --arg password "$password" --arg invitation "$REGISTRATION_INVITE" \
  '{username:"candidato-ci",password:$password,invitation:$invitation,profile:{name:"Desarrollo Java",roles:"Java",email:"candidato@example.invalid",uiLocale:"ES"}}')
status=$(curl -fsS -o /dev/null -w '%{http_code}' -b "$candidate" -H "X-XSRF-TOKEN: $(token "$candidate")" \
  -H 'Content-Type: application/json' --data "$payload" "$base/api/register")
test "$status" = 201
login "$candidate" candidato-ci "$password"
profile=$(curl -fsS -b "$candidate" "$base/api/profiles" | jq -er '.[0].id')

printf '%s\n' 'Desarrollador Java con experiencia en Spring Boot y PostgreSQL.' > "$temp/cv.txt"
curl -fsS -b "$candidate" -H "X-XSRF-TOKEN: $(token "$candidate")" -F "file=@$temp/cv.txt;type=text/plain" \
  "$base/api/profiles/$profile/resume" >/dev/null
state=''
for attempt in $(seq 1 20); do
  draft=$(curl -fsS -b "$candidate" "$base/api/profiles/$profile/resume/draft")
  state=$(jq -r '.state' <<< "$draft")
  case "$state" in READY|FAILED) break ;; esac
  sleep 1
done
test "$state" = READY
jq -e '.text | contains("Desarrollador Java de prueba")' <<< "$draft"
curl -fsS -b "$candidate" -o "$temp/draft.docx" "$base/api/profiles/$profile/resume/draft/docx"
unzip -tq "$temp/draft.docx"

vacancy=$(json_request POST /api/vacancies '{"title":"Desarrollador Java","company":"Empresa simulada","location":"Remoto","description":"Spring Boot y PostgreSQL","url":"https://example.invalid/pruebas/java"}' | jq -er '.id')
curl -fsS -b "$candidate" "$base/api/profiles/$profile/matches" | jq -e --argjson id "$vacancy" 'any(.[]; .id == $id)'

payload=$(jq -nc --argjson id "$vacancy" '{vacancyId:$id,status:"SENT"}')
endpoint="/api/profiles/$profile/applications"
application=$(json_request POST "$endpoint" "$payload" | jq -er '.id')
test "$(json_request POST "$endpoint" "$payload" | jq -er '.id')" = "$application"
json_request PATCH "$endpoint/$application" '{"status":"INTERVIEW","notes":"Simulación local"}'
curl -fsS -b "$candidate" "$base$endpoint" | jq -e --argjson id "$application" \
  'length == 1 and .[0].id == $id and .[0].status == "INTERVIEW"'
curl -fsS -b "$candidate" "$base$endpoint/$application/history" | jq -e \
  'map(.status) | sort == ["INTERVIEW","SENT"]'

admin="$temp/admin"
login "$admin" "$ADMIN_USERNAME" "$ADMIN_PASSWORD"
curl -fsS -b "$admin" "$base/v3/api-docs" | jq -e '.paths | has("/api/profiles")'
test "$(curl -s -o /dev/null -w '%{http_code}' -b "$candidate" "$base/v3/api-docs")" = 403

# Observability is restricted to the superadministrator and uses the fixture SMTP server.
url="$base/api/admin/observability"
test "$(curl -s -o /dev/null -w '%{http_code}' "$url")" = 401
test "$(curl -s -o /dev/null -w '%{http_code}' -b "$candidate" "$url")" = 403
test "$(curl -s -o /dev/null -w '%{http_code}' -b "$candidate" -H "X-XSRF-TOKEN: $(token "$candidate")" -X POST "$url/test")" = 403
curl -fsS -b "$admin" "$url" | jq -e '.mailConfigured'
test "$(curl -fsS -o /dev/null -w '%{http_code}' -b "$admin" -H "X-XSRF-TOKEN: $(token "$admin")" -X POST "$url/test")" = 202
for attempt in $(seq 1 25); do
  if curl -fsS -b "$admin" "$url" | jq -e 'any(.incidents[]; .code == "TEST" and .delivery == "SENT")'; then break; fi
  sleep 1
done
curl -fsS -b "$admin" "$url" | jq -e 'any(.incidents[]; .code == "TEST" and .delivery == "SENT")'
grep -qi '^To: operator@example.invalid' "$temp/alert.eml"
grep -q 'Alerta de prueba' "$temp/alert.eml"

# Exercise a real detection rule using rejected requests against the isolated test app.
for attempt in $(seq 1 12); do
  test "$(curl -s -o /dev/null -w '%{http_code}' -b "$candidate" "$url")" = 403
done
detected='any(.incidents[]; .code == "ACCESS_DENIED" and .occurrences >= 10 and .delivery == "SENT")'
for attempt in $(seq 1 50); do
  if curl -fsS -b "$admin" "$url?limit=50" | jq -e "$detected" >/dev/null; then break; fi
  sleep 2
done
curl -fsS -b "$admin" "$url?limit=50" | jq -e "$detected"
grep -q 'Accesos rechazados' "$temp/alert.eml"
test "$(grep -ic '^To: operator@example.invalid' "$temp/alert.eml")" -eq 2

# The chat can read and prepare changes only for the authenticated candidate.
chat_request() {
  local message=$1
  jq -nc --argjson id "$profile" --arg message "$message" '{profileId:$id,message:$message}'
}
json_request POST /api/job-chat "$(chat_request 'Busca vacantes de Java')" | jq -e --argjson id "$vacancy" \
  'any(.jobs[]; .id == $id)'
test "$(curl -sS -o /dev/null -w '%{http_code}' -b "$admin" -H "X-XSRF-TOKEN: $(token "$admin")" \
  -H 'Content-Type: application/json' --data "$(chat_request 'Estado de mis postulaciones')" "$base/api/job-chat")" = 404
json_request POST /api/job-chat "$(chat_request 'Enséñame el perfil de María')" | jq -e \
  '.jobs == [] and .applications == [] and .proposal == null and (.text | contains("fuera de su alcance"))'
proposal=$(json_request POST /api/job-chat "$(chat_request 'Mejora mi CV')" | jq -er '.proposal.id')
curl -fsS -b "$candidate" "$base/api/profiles/$profile/resume/draft" | jq -e \
  '.text | contains("Desarrollador Java de prueba")'
confirm=$(jq -nc --arg id "$proposal" '{id:$id}')
json_request POST /api/job-chat/confirm "$confirm"
curl -fsS -b "$candidate" "$base/api/profiles/$profile/resume/draft" | jq -e \
  '.text | contains("Perfil profesional revisado con Java")'
test "$(curl -sS -o /dev/null -w '%{http_code}' -b "$candidate" -H "X-XSRF-TOKEN: $(token "$candidate")" \
  -H 'Content-Type: application/json' --data "$confirm" "$base/api/job-chat/confirm")" = 409

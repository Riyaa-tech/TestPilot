#!/usr/bin/env bash
# Checks a deployment from OUTSIDE, using public addresses only (no secrets needed).
#   ./verify.sh https://A-B-C-D.sslip.io [https://testpilot-xyz.vercel.app]
# Run by the deploy workflow after each deploy; you can run it from any computer with curl.
# Exit code 0 = every check passed.
set -uo pipefail
vm="${1:?usage: verify.sh <vm-url> [dashboard-url]}"; vm="${vm%/}"
dash="${2:-}"; dash="${dash%/}"
curl_opts=(-sS --max-time 20 ${VERIFY_INSECURE:+-k})
fails=0
check() {  # check <description> <command...>
  if out="$("${@:2}" 2>&1)"; then echo "PASS  $1"; else echo "FAIL  $1"; echo "      $out" | head -3; fails=$((fails+1)); fi
}
has() { grep -q -- "$1" <<<"$2" || { echo "missing: $1"; return 1; }; }

info="$(curl "${curl_opts[@]}" "$vm/api/v1/system/info" || true)"
check "backend answers over HTTPS"                 has '"name":"TestPilot"' "$info"
check "database migrations applied (schema 7+)"    grep -Eq '"schemaVersion":"([7-9]|[1-9][0-9])"' <<<"$info"
check "ML service up with model p-tcpci-v1"        has '"model_version":"p-tcpci-v1"' "$info"
check "ML service in shadow mode"                  has '"mode":"shadow"' "$info"
check "webhook secret configured"                  has '"webhookSecretConfigured":true' "$info"
check "GitHub App configured"                      has '"appConfigured":true' "$info"
check "GitHub sign-in configured"                  has '"loginConfigured":true' "$info"

host="${vm#https://}"
code="$(curl "${curl_opts[@]}" -o /dev/null -w '%{http_code} %{redirect_url}' "http://$host/" || true)"
check "HTTP redirects to HTTPS"                    grep -Eq '^30[18] https://' <<<"$code"
hdrs="$(curl "${curl_opts[@]}" -o /dev/null -D - "$vm/" || true)"
check "HSTS header set"                            grep -qi '^strict-transport-security' <<<"$hdrs"
code="$(curl "${curl_opts[@]}" -o /dev/null -w '%{http_code}' -X POST "$vm/api/v1/github/webhook" \
        -H 'X-GitHub-Event: ping' -H 'Content-Type: application/json' -d '{}' || true)"
check "unsigned webhook rejected (401)"            test "$code" = 401
code="$(curl "${curl_opts[@]}" -o /dev/null -w '%{http_code}' -X POST "$vm/api/v1/selections" \
        -H 'Content-Type: application/json' -d '{}' || true)"
check "selection API needs an OIDC token (401)"    test "$code" = 401
code="$(curl "${curl_opts[@]}" -o /dev/null -w '%{http_code}' "$vm/api/v1/dashboard/repositories" || true)"
check "dashboard data needs sign-in (401)"         test "$code" = 401
docs="$(curl "${curl_opts[@]}" "$vm/v3/api-docs"; curl "${curl_opts[@]}" "$vm/api/v3/api-docs")"
check "API docs not public"                        bash -c '[ -n "$1" ] && ! grep -q "\"openapi\"" <<<"$1"' _ "$docs"

if [ -n "$dash" ]; then
  page="$(curl "${curl_opts[@]}" "$dash/" || true)"
  check "dashboard page served"                    has '<div id="root">' "$page"
  info2="$(curl "${curl_opts[@]}" "$dash/api/v1/system/info" || true)"
  check "dashboard forwards /api to the backend"   has '"model_version":"p-tcpci-v1"' "$info2"
  start="$(curl "${curl_opts[@]}" -o /dev/null -D - "$dash/oauth2/authorization/github" || true)"
  check "sign-in starts at GitHub"                 grep -qi '^location: https://github.com/login/oauth/authorize' <<<"$start"
  enc="$(python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1],safe=""))' "$dash/login/oauth2/code/github" 2>/dev/null || echo x)"
  check "sign-in returns to the dashboard address" grep -qiF -e "redirect_uri=$enc" -e "redirect_uri=$dash/login/oauth2/code/github" <<<"$start"
  check "sign-in session cookie is Secure+HttpOnly" grep -Eqi '^set-cookie: JSESSIONID=.*Secure.*HttpOnly' <<<"$start"
fi

echo; [ "$fails" = 0 ] && echo "all checks passed" || echo "$fails check(s) failed"
exit $(( fails > 0 ))

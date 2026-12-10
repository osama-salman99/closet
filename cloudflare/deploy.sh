#!/bin/bash
# Uploads the Worker next to this script to your Cloudflare account and turns on its workers.dev address.
#   CLOUDFLARE_ENV  a file with CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID (default /root/.secrets/cloudflare.env)
#   CLOSET_ENV      Closet's settings file, which gets CLOSET_AI_URL and a new CLOSET_AI_TOKEN on the first run
#                   (default /root/.secrets/closet.env)
#   WORKER          the Worker's name (default closet-ai)
# Prints outcomes only, never a secret.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
set -a; . "${CLOUDFLARE_ENV:-/root/.secrets/cloudflare.env}"; set +a
ENV="${CLOSET_ENV:-/root/.secrets/closet.env}"
WORKER="${WORKER:-closet-ai}"
if ! command grep -q '^CLOSET_AI_TOKEN=' "$ENV" 2>/dev/null; then
  umask 077
  printf 'CLOSET_AI_TOKEN=%s\n' "$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 40)" >> "$ENV"
  echo "made a new shared token"
fi
chmod 600 "$ENV"
H="Authorization: Bearer $CLOUDFLARE_API_TOKEN"
API="https://api.cloudflare.com/client/v4/accounts/$CLOUDFLARE_ACCOUNT_ID/workers"
META="$(mktemp)"; chmod 600 "$META"
python3 - "$ENV" "$META" <<'PY'
import json, sys
tok = [l.split('=', 1)[1].strip() for l in open(sys.argv[1]) if l.startswith('CLOSET_AI_TOKEN=')][0]
json.dump({"main_module": "worker.js", "compatibility_date": "2026-11-01",
           "bindings": [{"type": "ai", "name": "AI"}, {"type": "secret_text", "name": "TOKEN", "text": tok}]}, open(sys.argv[2], 'w'))
PY
curl -s -m 60 -X PUT -H "$H" "$API/scripts/$WORKER" \
  -F "metadata=@$META;type=application/json" \
  -F "worker.js=@$HERE/worker.js;type=application/javascript+module" \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print('upload:', d.get('success'), [(e.get('code'), e.get('message','')[:200]) for e in d.get('errors') or []])"
rm -f "$META"
curl -s -m 30 -X POST -H "$H" -H 'Content-Type: application/json' "$API/scripts/$WORKER/subdomain" -d '{"enabled":true,"previews_enabled":false}' \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print('public address on:', d.get('success'), [(e.get('code'), e.get('message','')[:200]) for e in d.get('errors') or []])"
SUB="$(curl -s -m 30 -H "$H" "$API/subdomain" | python3 -c "import json,sys; print((json.load(sys.stdin).get('result') or {}).get('subdomain',''))")"
if ! command grep -q '^CLOSET_AI_URL=' "$ENV"; then printf 'CLOSET_AI_URL=https://%s.%s.workers.dev\n' "$WORKER" "$SUB" >> "$ENV"; fi
echo "address: https://$WORKER.$SUB.workers.dev"

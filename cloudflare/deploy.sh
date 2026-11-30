#!/bin/bash
# Runs on the VPS as root: uploads the "closet-ai" Worker next to this script.
# The shared token lives in /root/.secrets/closet.env (made here on the first run). Prints outcomes only, never a secret.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
set -a; . /root/.secrets/cloudflare.env; set +a
ENV=/root/.secrets/closet.env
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
curl -s -m 60 -X PUT -H "$H" "$API/scripts/closet-ai" \
  -F "metadata=@$META;type=application/json" \
  -F "worker.js=@$HERE/worker.js;type=application/javascript+module" \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print('upload:', d.get('success'), [(e.get('code'), e.get('message','')[:200]) for e in d.get('errors') or []])"
rm -f "$META"
curl -s -m 30 -X POST -H "$H" -H 'Content-Type: application/json' "$API/scripts/closet-ai/subdomain" -d '{"enabled":true,"previews_enabled":false}' \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print('public address on:', d.get('success'), [(e.get('code'), e.get('message','')[:200]) for e in d.get('errors') or []])"
SUB="$(curl -s -m 30 -H "$H" "$API/subdomain" | python3 -c "import json,sys; print((json.load(sys.stdin).get('result') or {}).get('subdomain',''))")"
if ! command grep -q '^CLOSET_AI_URL=' "$ENV"; then printf 'CLOSET_AI_URL=https://closet-ai.%s.workers.dev\n' "$SUB" >> "$ENV"; fi
echo "address: https://closet-ai.$SUB.workers.dev"

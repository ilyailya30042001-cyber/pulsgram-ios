#!/bin/bash
# Creates $SECRETS_DIR/ios-configuration.json for Make.py from telegram-api.txt and the Apple Team ID.
# The file holds api_id/api_hash: it stays outside git.
set -e
KIT=$(cd "$(dirname "$0")/.." && pwd)
source "$KIT/config.env"
API="$SECRETS_DIR/telegram-api.txt"
[ -f "$API" ] || { echo "Нет $API (возьми из pulsgram-secrets.zip)"; exit 1; }
API_ID=$(grep -E '^api_id' "$API" | cut -d= -f2 | tr -d ' \r')
API_HASH=$(grep -E '^api_hash' "$API" | cut -d= -f2 | tr -d ' \r')
[ -n "$API_ID" ] && [ -n "$API_HASH" ] || { echo "Не нашёл api_id/api_hash в $API"; exit 1; }
TEAM_ID=${TEAM_ID:-$(cat "$SECRETS_DIR/apple-team-id.txt" 2>/dev/null || true)}
[ -n "$TEAM_ID" ] || { read -r -p "Apple Team ID (10 символов, developer.apple.com → Membership): " TEAM_ID; }
echo "$TEAM_ID" > "$SECRETS_DIR/apple-team-id.txt"
cat > "$SECRETS_DIR/ios-configuration.json" <<EOF
{
	"bundle_id": "$BUNDLE_ID",
	"api_id": "$API_ID",
	"api_hash": "$API_HASH",
	"team_id": "$TEAM_ID",
	"is_internal_build": "false",
	"is_appstore_build": "false",
	"appstore_id": "0",
	"app_specific_url_scheme": "$URL_SCHEME",
	"premium_iap_product_id": "",
	"enable_siri": false,
	"enable_icloud": false
}
EOF
chmod 600 "$SECRETS_DIR/ios-configuration.json"
echo "Готово: $SECRETS_DIR/ios-configuration.json"

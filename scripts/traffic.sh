#!/usr/bin/env bash
set -euo pipefail

traffic_url="${1:-http://127.0.0.1:8080/api/services}"
if [[ $# -gt 0 ]]; then
  shift
fi

traffic_dir="$(mktemp -d "${TMPDIR:-/tmp}/service-monitor-traffic.XXXXXX")"
headers_file="$traffic_dir/headers"
cleanup() {
  rm -f "$headers_file"
  rmdir "$traffic_dir"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

read_header() {
  awk -v name="$1:" '
    tolower($1) == name {
      sub(/^[^:]*:[[:space:]]*/, "")
      sub(/\r$/, "")
      value = $0
    }
    END { print (value == "" ? "unknown" : value) }
  ' "$headers_file"
}

while true; do
  : > "$headers_file"
  status="$(curl --silent --show-error --connect-timeout 2 --max-time 5 \
    --dump-header "$headers_file" --output /dev/null --write-out '%{http_code}' \
    "$@" "$traffic_url")" || status="000"
  printf '%s Host: %s, Version: %s, HTTP: %s, Request-ID: %s\n' \
    "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" \
    "$(read_header x-pod-name)" "$(read_header x-app-version)" \
    "$status" "$(read_header x-request-id)"
  sleep "${TRAFFIC_INTERVAL:-1}"
done

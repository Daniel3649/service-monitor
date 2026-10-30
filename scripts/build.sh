#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$project_dir"

app_version="${APP_VERSION:-0.0.1}"

build_app() {
  printf 'Building shared app/worker image for version %s...\n' "$app_version"
  docker build --build-arg "APP_VERSION=$app_version" \
    -t "service-monitor:$app_version" ./backend
}

build_worker() {
  build_app
}

build_migrate() {
  printf 'Building migrations image for version %s...\n' "$app_version"
  docker build -f backend/Dockerfile.migrate \
    -t "service-monitor-migrations:$app_version" ./backend
}

build_frontend() {
  printf 'Building frontend image for version %s...\n' "$app_version"
  docker build -t "service-monitor-frontend:$app_version" ./frontend
}

build_prober() {
  printf 'Building business prober image for version %s...\n' "$app_version"
  docker build -f prober/Dockerfile -t "service-monitor-business-prober:$app_version" .
}

if [[ $# -gt 1 ]]; then
  printf 'Expected a single build stage.\n' >&2
  exit 2
fi

build_stage="${1:-all}"
case "$build_stage" in
  all|app|worker|migrate|frontend|prober) ;;
  *)
    printf 'Usage: %s [all|app|worker|migrate|frontend|prober]\n' "$0" >&2
    exit 2
    ;;
esac

printf 'Configuring Docker to build images inside Minikube...\n'
docker_env="$(minikube docker-env --shell bash)"
eval "$docker_env"

case "$build_stage" in
  all)
    build_app
    build_migrate
    build_frontend
    build_prober
    ;;
  app) build_app ;;
  worker) build_worker ;;
  migrate) build_migrate ;;
  frontend) build_frontend ;;
  prober) build_prober ;;
esac

printf 'Build completed successfully for version %s.\n' "$app_version"

#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$project_dir"

namespace="service-monitor"
postgres_timeout="${POSTGRES_TIMEOUT:-180s}"
migration_timeout="${MIGRATION_TIMEOUT:-300s}"
rollout_timeout="${ROLLOUT_TIMEOUT:-180s}"

render_image_manifest() {
  local manifest="$1"
  local container="$2"
  local image="$3"
  local image_patch

  image_patch="$(printf '{"spec":{"template":{"spec":{"containers":[{"name":"%s","image":"%s"}]}}}}' \
    "$container" "$image")"
  kubectl patch --local -f "$manifest" --type=strategic \
    --patch "$image_patch" -o yaml
}

deploy_prepare() {
  if [[ ! -f k8s/backend/shared/database-secrets.yml ]]; then
    printf 'Missing Secret manifest: k8s/backend/shared/database-secrets.yml\n' >&2
    exit 1
  fi

  printf 'Preparing namespace and database configuration...\n'
  kubectl apply -f k8s/namespace.yml
  kubectl -n "$namespace" apply -f k8s/backend/shared/
}

deploy_postgres() {
  printf 'Deploying PostgreSQL...\n'
  kubectl -n "$namespace" apply -f k8s/backend/postgres/
  kubectl -n "$namespace" rollout status statefulset/postgres-stateful \
    --timeout="$postgres_timeout"
}

deploy_migrate() {
  local migration_job
  local migration_manifest

  printf 'Running migrations for version %s...\n' "$app_version"
  migration_manifest="$(render_image_manifest k8s/backend/liquibase/job.yml liquibase \
    "service-monitor-migrations:$app_version")"
  kubectl -n "$namespace" apply -f k8s/backend/liquibase/config-map.yml
  migration_job="$(
    printf '%s\n' "$migration_manifest" |
      kubectl -n "$namespace" create -f - -o name
  )"
  printf 'Waiting for %s...\n' "$migration_job"

  if ! kubectl -n "$namespace" wait --for=condition=complete \
    "$migration_job" --timeout="$migration_timeout"; then
    printf 'Migrations did not complete successfully. Deployment stopped.\n' >&2
    printf 'Check logs: kubectl -n %s logs %s\n' "$namespace" "$migration_job" >&2
    exit 1
  fi
}

deploy_workload() {
  local manifest="$1"
  local container="$2"
  local image="$3"
  local deployment="$4"
  local workload_manifest

  workload_manifest="$(render_image_manifest "$manifest" "$container" "$image")"
  printf '%s\n' "$workload_manifest" |
    kubectl -n "$namespace" apply -f -
  kubectl -n "$namespace" rollout status "deployment/$deployment" \
    --timeout="$rollout_timeout"
}

deploy_app() {
  printf 'Deploying app version %s...\n' "$app_version"
  kubectl -n "$namespace" apply \
    -f k8s/backend/app/config-map.yml -f k8s/backend/app/service.yml
  deploy_workload k8s/backend/app/deployment.yml app \
    "service-monitor:$app_version" app-deployment
}

deploy_worker() {
  printf 'Deploying worker version %s...\n' "$app_version"
  kubectl -n "$namespace" apply -f k8s/backend/worker/config-map.yml
  deploy_workload k8s/backend/worker/deployment.yml worker \
    "service-monitor:$app_version" worker-deployment
}

deploy_frontend() {
  printf 'Deploying frontend version %s...\n' "$app_version"
  kubectl -n "$namespace" apply \
    -f k8s/frontend/config-map.yml -f k8s/frontend/service.yml
  deploy_workload k8s/frontend/deployment.yml frontend \
    "service-monitor-frontend:$app_version" frontend-deployment
}

deploy_ingress() {
  printf 'Deploying Ingress...\n'
  kubectl -n "$namespace" apply -f k8s/ingress.yml
}

if [[ $# -gt 1 ]]; then
  printf 'Expected a single deployment stage.\n' >&2
  exit 2
fi

deploy_stage="${1:-all}"
case "$deploy_stage" in
  all|migrate|app|worker|frontend)
    app_version="${APP_VERSION:-0.0.1}"
    if [[ ! "$app_version" =~ ^[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,127}$ ]]; then
      printf 'APP_VERSION must be a valid Docker image tag: %s\n' "$app_version" >&2
      exit 2
    fi
    ;;
esac

case "$deploy_stage" in
  all)
    deploy_prepare
    deploy_postgres
    deploy_migrate
    deploy_app
    deploy_worker
    deploy_frontend
    deploy_ingress
    printf 'Deployment completed successfully.\n'
    ;;
  prepare) deploy_prepare ;;
  postgres) deploy_postgres ;;
  migrate) deploy_migrate ;;
  app) deploy_app ;;
  worker) deploy_worker ;;
  frontend) deploy_frontend ;;
  ingress) deploy_ingress ;;
  *)
    printf 'Usage: %s [all|prepare|postgres|migrate|app|worker|frontend|ingress]\n' "$0" >&2
    exit 2
    ;;
esac

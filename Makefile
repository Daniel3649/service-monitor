.PHONY: deploy deploy-prepare deploy-postgres deploy-app
.PHONY: k8s-pods k8s-scale restart app-port-forward
.PHONY: build build-app build-worker build-migrate build-frontend build-deploy
.PHONY: helm-repos traefik-deploy helm-lint helm-template
.PHONY: logging-deploy victoria-logs-deploy vector-deploy grafana-deploy logging-pods
.PHONY: victoria-logs-port-forward grafana-port-forward grafana-credentials
.PHONY: build-prober restart-prober prober-test prober-port-forward prober-logs
.PHONY: slo-test
.PHONY: grafana-dashboard grafana-dashboard-test grafana-integration-test grafana-template
.PHONY: demo-run demo-status demo-restore demo-test demo-help

APP_VERSION ?= 0.0.1
REPLICAS ?= 3
HELM_TIMEOUT ?= 10m
APP_ENV ?= local
GRAFANA_CHART_VERSION ?= 14.2.0
SCENARIO ?= normal
DURATION ?= 180
DEMO_CONTEXT ?= minikube
DEMO_NAMESPACE ?= service-monitor
export DEMO_SCENARIO = $(SCENARIO)
export DEMO_DURATION_SECONDS = $(DURATION)
export DEMO_CONTEXT DEMO_NAMESPACE

demo-run:
	node scripts/demo.mjs run

demo-status:
	node scripts/demo.mjs status

demo-restore:
	node scripts/demo.mjs restore

demo-test:
	node --test scripts/tests/demo.test.mjs

demo-help:
	node scripts/demo.mjs help

build-deploy:
	$(MAKE) build
	$(MAKE) deploy
	$(MAKE) restart

deploy:
	$(MAKE) deploy-prepare
	$(MAKE) deploy-postgres
	$(MAKE) deploy-app

deploy-prepare:
	@test -f k8s/backend/shared/database-secrets.yml || \
		{ printf 'Missing Secret manifest: k8s/backend/shared/database-secrets.yml\n' >&2; exit 1; }
	@test -f k8s/backend/shared/postgres-exporter-secrets.yml || \
		{ printf 'Missing Secret manifest: k8s/backend/shared/postgres-exporter-secrets.yml; copy postgres-exporter-secrets.example.yml and set the password\n' >&2; exit 1; }
	kubectl apply -f k8s/namespace.yml
	kubectl -n service-monitor apply -f k8s/backend/shared/database-secrets.yml
	kubectl -n service-monitor apply -f k8s/backend/shared/postgres-exporter-secrets.yml

deploy-postgres:
	helm upgrade --install service-monitor-db ./helm/service-monitor-db \
		-n service-monitor --wait --timeout "$(HELM_TIMEOUT)"

deploy-app:
	helm upgrade --install service-monitor ./helm/service-monitor \
		-n service-monitor \
		--set-string imageTag="$(APP_VERSION)" \
		--set-string environment="$(APP_ENV)" \
		--wait --timeout "$(HELM_TIMEOUT)"

helm-repos:
	helm repo add traefik https://traefik.github.io/charts
	helm repo add vm https://victoriametrics.github.io/helm-charts/
	helm repo add vector https://helm.vector.dev
	helm repo add grafana-community https://grafana-community.github.io/helm-charts
	helm repo update

traefik-deploy:
	helm upgrade --install traefik traefik/traefik \
		--version 41.7.1 \
		-n kube-system \
		-f helm/traefik/values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

helm-lint:
	helm lint ./helm/service-monitor-db ./helm/service-monitor

helm-template:
	helm template service-monitor-db ./helm/service-monitor-db -n service-monitor
	helm template service-monitor ./helm/service-monitor -n service-monitor \
		--set-string imageTag="$(APP_VERSION)" \
		--set-string environment="$(APP_ENV)"

k8s-pods:
	kubectl -n service-monitor get pods -o wide

k8s-scale:
	kubectl -n service-monitor scale deployment/app-deployment deployment/worker-deployment deployment/frontend-deployment --replicas=$(REPLICAS)
	kubectl -n service-monitor rollout status deployment/app-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/worker-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/frontend-deployment --timeout=180s

restart:
	kubectl -n service-monitor rollout restart deployment/app-deployment deployment/worker-deployment deployment/frontend-deployment
	kubectl -n service-monitor rollout status deployment/app-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/worker-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/frontend-deployment --timeout=180s
	$(MAKE) restart-prober

restart-prober:
	@if kubectl -n service-monitor get deployment/business-prober-deployment >/dev/null 2>&1; then \
		kubectl -n service-monitor rollout restart deployment/business-prober-deployment && \
		kubectl -n service-monitor rollout status deployment/business-prober-deployment --timeout=180s; \
	fi

app-port-forward:
	kubectl -n kube-system port-forward svc/traefik 8080:80

build: build-app build-migrate build-frontend build-prober

build-app:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh app

build-worker: build-app

build-migrate:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh migrate

build-frontend:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh frontend

build-prober:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh prober

prober-test:
	./backend/gradlew -p prober test

slo-test:
	@test -n "$$SLO_TEST_VM_URL" || \
		{ printf 'Set SLO_TEST_VM_URL to an isolated test VictoriaMetrics URL\n' >&2; exit 1; }
	node --test monitoring/tests/business-slo.test.mjs

prober-port-forward:
	kubectl -n service-monitor port-forward svc/business-prober 9500:9500

prober-logs:
	kubectl -n service-monitor logs deployment/business-prober-deployment --follow

logging-deploy:
	$(MAKE) victoria-logs-deploy
	$(MAKE) vector-deploy
	$(MAKE) grafana-deploy

victoria-logs-deploy:
	helm upgrade --install vls vm/victoria-logs-single \
		-n logging --create-namespace \
		-f helm/logging/victoria-logs-values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

vector-deploy:
	helm upgrade --install vector vector/vector \
		-n logging \
		-f helm/logging/vector-values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

grafana-deploy:
	helm upgrade --install grafana grafana-community/grafana \
		--version "$(GRAFANA_CHART_VERSION)" \
		-n logging --create-namespace \
		-f helm/logging/grafana-values.yaml \
		--set-file dashboards.service-monitor.business-slo.json=monitoring/grafana/service-monitor-business-slo.json \
		--wait --timeout "$(HELM_TIMEOUT)"

grafana-dashboard:
	node monitoring/grafana/build-dashboard.mjs

grafana-dashboard-test:
	node --test monitoring/tests/grafana-dashboard.test.mjs

grafana-integration-test:
	@test -n "$$GRAFANA_TEST_URL" -a -n "$$GRAFANA_TEST_VM_URL" || \
		{ printf 'Set GRAFANA_TEST_URL and GRAFANA_TEST_VM_URL to isolated test services\n' >&2; exit 1; }
	node --test monitoring/tests/grafana-integration.test.mjs

grafana-template:
	helm template grafana grafana-community/grafana \
		--version "$(GRAFANA_CHART_VERSION)" \
		-n logging \
		-f helm/logging/grafana-values.yaml \
		--set-file dashboards.service-monitor.business-slo.json=monitoring/grafana/service-monitor-business-slo.json

victoria-metrics-deploy:
	helm upgrade --install vm vm/victoria-metrics-single \
      --version 0.49.0 \
      --namespace monitoring \
      --create-namespace \
      -f helm/monitoring/guide-vmsingle-values.yaml \
      -f helm/monitoring/victoria-metrics-values.yaml \
      --wait \
      --timeout 5m

logging-pods:
	kubectl -n logging get pods -o wide

victoria-logs-port-forward:
	kubectl -n logging port-forward \
		svc/vls-victoria-logs-single-server 9428:9428

grafana-port-forward:
	kubectl -n logging port-forward \
		svc/grafana 3000:80

victoria-metrics-port-forward:
	kubectl -n monitoring port-forward \
      svc/vm-victoria-metrics-single-server \
      8428:8428

grafana-credentials:
	@kubectl -n logging get secret grafana \
		-o go-template='{{printf "Login: %s\nPassword: %s\n" (index .data "admin-user" | base64decode) (index .data "admin-password" | base64decode)}}'

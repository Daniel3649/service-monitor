.PHONY: deploy deploy-prepare deploy-postgres deploy-app
.PHONY: k8s-pods k8s-scale restart app-port-forward
.PHONY: build build-app build-worker build-migrate build-frontend build-deploy
.PHONY: build-demo-versions
.PHONY: rolling-start rolling-update
.PHONY: helm-repos envoy-gateway-deploy gateway-wait gateway-status helm-lint helm-template
.PHONY: observability-deploy logging-deploy victoria-logs-deploy vector-deploy grafana-deploy logging-pods
.PHONY: victoria-logs-port-forward grafana-port-forward grafana-credentials
.PHONY: build-prober restart-prober prober-test prober-port-forward prober-logs
.PHONY: grafana-template
.PHONY: victoria-metrics-deploy victoria-metrics-port-forward
.PHONY: alerting-secrets alerting-deploy alerting-template vmalert-port-forward alertmanager-port-forward

APP_VERSION ?= 0.0.1
APP_IMAGE_TAG ?= $(APP_VERSION)
APP_VALUES ?= ./helm/service-monitor/values.yaml
DEMO_V1_VERSION ?= v1.0.0
DEMO_V2_VERSION ?= v2.0.0
REPLICAS ?= 3
HELM_TIMEOUT ?= 10m
APP_ENV ?= local
GRAFANA_CHART_VERSION ?= 14.2.0
ALERTING_CHART_VERSION ?= 0.52.1
ENVOY_GATEWAY_CHART_VERSION ?= v1.10.0
VECTOR_CHART_VERSION ?= 0.61.0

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
		-f "$(APP_VALUES)" \
		--set-string imageTag="$(APP_VERSION)" \
		--set-string app.imageTag="$(APP_IMAGE_TAG)" \
		--set-string environment="$(APP_ENV)" \
		--wait --timeout "$(HELM_TIMEOUT)"
	$(MAKE) gateway-wait

helm-repos:
	helm repo add vm https://victoriametrics.github.io/helm-charts/
	helm repo add vector https://helm.vector.dev
	helm repo add grafana-community https://grafana-community.github.io/helm-charts
	helm repo update

envoy-gateway-deploy:
	helm upgrade --install eg oci://docker.io/envoyproxy/gateway-helm \
		--version "$(ENVOY_GATEWAY_CHART_VERSION)" \
		-n envoy-gateway-system --create-namespace \
		-f helm/envoy-gateway/values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

gateway-wait:
	kubectl -n service-monitor wait gateway/service-monitor \
		--for=condition=Programmed --timeout="$(HELM_TIMEOUT)"
	kubectl -n envoy-gateway-system rollout status deployment/service-monitor-gateway \
		--timeout="$(HELM_TIMEOUT)"
	kubectl -n service-monitor wait httproute/service-monitor-api httproute/service-monitor-frontend \
		--for=jsonpath='{.status.parents[0].conditions[?(@.type=="Accepted")].status}'=True \
		--timeout="$(HELM_TIMEOUT)"
	kubectl -n service-monitor wait httproute/service-monitor-api httproute/service-monitor-frontend \
		--for=jsonpath='{.status.parents[0].conditions[?(@.type=="ResolvedRefs")].status}'=True \
		--timeout="$(HELM_TIMEOUT)"
	kubectl -n service-monitor wait clienttrafficpolicy/service-monitor envoyextensionpolicy/service-monitor-trace \
		--for=jsonpath='{.status.ancestors[0].conditions[?(@.type=="Accepted")].status}'=True \
		--timeout="$(HELM_TIMEOUT)"

gateway-status:
	kubectl get gatewayclass/service-monitor-envoy
	kubectl -n service-monitor get gateway,httproute,clienttrafficpolicy,envoyextensionpolicy
	kubectl -n envoy-gateway-system get pods,svc

helm-lint:
	helm lint ./helm/service-monitor-db ./helm/service-monitor
	helm lint ./helm/service-monitor -f ./helm/strategies/rolling/values.yaml

helm-template:
	helm template service-monitor-db ./helm/service-monitor-db -n service-monitor
	helm template service-monitor ./helm/service-monitor -n service-monitor \
		-f "$(APP_VALUES)" \
		--set-string imageTag="$(APP_VERSION)" \
		--set-string app.imageTag="$(APP_IMAGE_TAG)" \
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
	kubectl -n envoy-gateway-system port-forward svc/service-monitor-gateway 8080:80

build: build-app build-migrate build-frontend build-prober

build-app:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh app

build-demo-versions:
	$(MAKE) build-app APP_VERSION="$(DEMO_V1_VERSION)"
	$(MAKE) build-app APP_VERSION="$(DEMO_V2_VERSION)"

rolling-start:
	$(MAKE) deploy-app APP_VALUES=./helm/strategies/rolling/values.yaml APP_IMAGE_TAG="$(DEMO_V1_VERSION)"

rolling-update:
	$(MAKE) deploy-app APP_VALUES=./helm/strategies/rolling/values.yaml APP_IMAGE_TAG="$(DEMO_V2_VERSION)"

build-worker: build-app

build-migrate:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh migrate

build-frontend:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh frontend

build-prober:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh prober

prober-test:
	./backend/gradlew -p prober test

prober-port-forward:
	kubectl -n service-monitor port-forward svc/business-prober 9500:9500

prober-logs:
	kubectl -n service-monitor logs deployment/business-prober-deployment --follow

observability-deploy:
	$(MAKE) victoria-metrics-deploy
	$(MAKE) alerting-deploy
	$(MAKE) logging-deploy

alerting-secrets:
	@test -f k8s/monitoring/telegram-secrets.yml || \
		{ printf 'Copy k8s/monitoring/telegram-secrets.example.yml to telegram-secrets.yml and fill in bot_token and chat_id\n' >&2; exit 1; }
	@if grep -q 'REPLACE_WITH_' k8s/monitoring/telegram-secrets.yml; then \
		printf 'Fill in bot_token and chat_id in k8s/monitoring/telegram-secrets.yml\n' >&2; exit 1; \
	fi
	kubectl create namespace monitoring --dry-run=client -o yaml | kubectl apply -f -
	kubectl -n monitoring apply --server-side --field-manager=service-monitor-alerting \
		-f k8s/monitoring/telegram-secrets.yml

alerting-deploy: alerting-secrets
	helm upgrade --install service-monitor-alerting vm/victoria-metrics-alert \
		--version "$(ALERTING_CHART_VERSION)" \
		-n monitoring --create-namespace \
		-f helm/monitoring/alerting-values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

alerting-template:
	@helm template service-monitor-alerting vm/victoria-metrics-alert \
		--version "$(ALERTING_CHART_VERSION)" \
		-n monitoring -f helm/monitoring/alerting-values.yaml

vmalert-port-forward:
	kubectl -n monitoring port-forward svc/service-monitor-alerting-vmalert 8880:8880

alertmanager-port-forward:
	kubectl -n monitoring port-forward svc/service-monitor-alerting-alertmanager 9093:9093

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
		--version "$(VECTOR_CHART_VERSION)" \
		-n logging \
		-f helm/logging/vector-values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

grafana-deploy:
	helm upgrade --install grafana grafana-community/grafana \
		--version "$(GRAFANA_CHART_VERSION)" \
		-n logging --create-namespace \
		--reset-values \
		-f helm/grafana/values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

grafana-template:
	helm template grafana grafana-community/grafana \
		--version "$(GRAFANA_CHART_VERSION)" \
		-n logging \
		-f helm/grafana/values.yaml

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

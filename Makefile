.PHONY: deploy deploy-prepare deploy-postgres deploy-app
.PHONY: k8s-pods k8s-scale k8s-port-forward
.PHONY: build build-app build-worker build-migrate build-frontend build-deploy
.PHONY: helm-lint helm-template
.PHONY: logging-deploy logging-port-forward

APP_VERSION ?= 0.0.1
REPLICAS ?= 3
HELM_TIMEOUT ?= 10m
APP_ENV ?= local

build-deploy:
	$(MAKE) build
	$(MAKE) deploy

deploy:
	$(MAKE) deploy-prepare
	$(MAKE) deploy-postgres
	$(MAKE) deploy-app

deploy-prepare:
	@test -f k8s/backend/shared/database-secrets.yml || \
		{ printf 'Missing Secret manifest: k8s/backend/shared/database-secrets.yml\n' >&2; exit 1; }
	kubectl apply -f k8s/namespace.yml
	kubectl -n service-monitor apply -f k8s/backend/shared/database-secrets.yml

deploy-postgres:
	helm upgrade --install service-monitor-db ./helm/service-monitor-db \
		-n service-monitor --wait --timeout "$(HELM_TIMEOUT)"

deploy-app:
	helm upgrade --install service-monitor ./helm/service-monitor \
		-n service-monitor \
		--set-string imageTag="$(APP_VERSION)" \
		--set-string environment="$(APP_ENV)" \
		--wait --timeout "$(HELM_TIMEOUT)"

k8s-pods:
	kubectl -n service-monitor get pods -o wide

k8s-scale:
	kubectl -n service-monitor scale deployment/app-deployment deployment/worker-deployment deployment/frontend-deployment --replicas=$(REPLICAS)
	kubectl -n service-monitor rollout status deployment/app-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/worker-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/frontend-deployment --timeout=180s

k8s-port-forward:
	kubectl -n kube-system port-forward svc/traefik 8080:80

build: build-app build-migrate build-frontend

build-app:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh app

build-worker: build-app

build-migrate:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh migrate

build-frontend:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh frontend

logging-deploy:
	helm upgrade --install vls vm/victoria-logs-single \
		-n logging --create-namespace \
		-f helm/logging/victoria-logs-values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"
	helm upgrade --install vector vector/vector \
		-n logging \
		-f helm/logging/vector-values.yaml \
		--wait --timeout "$(HELM_TIMEOUT)"

logging-port-forward:
	kubectl -n logging port-forward \
		svc/vls-victoria-logs-single-server 9428:9428

.PHONY: deploy deploy-prepare deploy-postgres deploy-migrate deploy-app deploy-worker deploy-frontend deploy-ingress
.PHONY: k8s-pods k8s-scale k8s-port-forward
.PHONY: build build-app build-worker build-migrate build-frontend build-deploy

APP_VERSION ?= 0.0.1
REPLICAS ?= 3

deploy:
	$(MAKE) deploy-prepare
	$(MAKE) deploy-postgres
	$(MAKE) deploy-migrate
	$(MAKE) deploy-app
	$(MAKE) deploy-worker
	$(MAKE) deploy-frontend
	$(MAKE) deploy-ingress

deploy-prepare:
	bash scripts/deploy.sh prepare

deploy-postgres:
	bash scripts/deploy.sh postgres

deploy-migrate:
	APP_VERSION="$(APP_VERSION)" bash scripts/deploy.sh migrate

deploy-app:
	APP_VERSION="$(APP_VERSION)" bash scripts/deploy.sh app

deploy-worker:
	APP_VERSION="$(APP_VERSION)" bash scripts/deploy.sh worker

deploy-frontend:
	APP_VERSION="$(APP_VERSION)" bash scripts/deploy.sh frontend

deploy-ingress:
	bash scripts/deploy.sh ingress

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

build-deploy:
	$(MAKE) build
	$(MAKE) deploy

build-app:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh app

build-worker: build-app

build-migrate:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh migrate

build-frontend:
	APP_VERSION="$(APP_VERSION)" bash scripts/build.sh frontend

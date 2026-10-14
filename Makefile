.PHONY: deploy deploy-prepare deploy-postgres deploy-migrate deploy-app deploy-worker deploy-frontend deploy-ingress
.PHONY: k8s-pods k8s-scale k8s-port-forward
.PHONY: build build-app build-worker build-migrate build-frontend build-deploy

APP_VERSION ?= 0.0.1
REPLICAS ?= 3

export APP_VERSION

deploy: deploy-prepare deploy-postgres deploy-migrate deploy-app deploy-worker deploy-frontend deploy-ingress
	@printf 'Deployment completed successfully.\n'

deploy-prepare:
	bash scripts/deploy.sh prepare

deploy-postgres:
	bash scripts/deploy.sh postgres

deploy-migrate:
	bash scripts/deploy.sh migrate

deploy-app:
	bash scripts/deploy.sh app

deploy-worker:
	bash scripts/deploy.sh worker

deploy-frontend:
	bash scripts/deploy.sh frontend

deploy-ingress:
	bash scripts/deploy.sh ingress

ifneq ($(filter deploy,$(if $(MAKECMDGOALS),$(MAKECMDGOALS),$(.DEFAULT_GOAL))),)
deploy-postgres: deploy-prepare
deploy-migrate: deploy-postgres
deploy-app: deploy-migrate
deploy-worker: deploy-app
deploy-frontend: deploy-worker
deploy-ingress: deploy-frontend
endif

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
	bash scripts/build.sh app

build-worker: build-app

build-migrate:
	bash scripts/build.sh migrate

build-frontend:
	bash scripts/build.sh frontend

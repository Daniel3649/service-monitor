.PHONY: deploy deploy-prepare deploy-postgres deploy-migrate deploy-app deploy-worker deploy-frontend deploy-ingress
.PHONY: k8s-pods k8s-scale k8s-port-forward

REPLICAS ?= 3

up:
	docker compose up -d --build

down:
	docker compose down

logs:
	docker compose logs -f

ps:
	docker compose ps

deploy:
	bash scripts/deploy.sh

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

k8s-pods:
	kubectl -n service-monitor get pods -o wide

k8s-scale:
	kubectl -n service-monitor scale deployment/app-deployment deployment/worker-deployment deployment/frontend-deployment --replicas=$(REPLICAS)
	kubectl -n service-monitor rollout status deployment/app-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/worker-deployment --timeout=180s
	kubectl -n service-monitor rollout status deployment/frontend-deployment --timeout=180s

k8s-port-forward:
	kubectl -n kube-system port-forward svc/traefik 8080:80

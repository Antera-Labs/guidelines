# =====================================================================
#  PJL Crédito · tareas del monorepo (ejecutar desde la raíz)
#  make help   → lista de tareas
# =====================================================================
COMPOSE     := docker compose -f docker-compose.yml
INFRA       := $(COMPOSE) up -d oracle correo
# En Windows, make no encuentra el bash de Git: correr.ps1 lo busca
ifeq ($(OS),Windows_NT)
NAVEGADOR   := powershell -NoProfile -ExecutionPolicy Bypass -File tests/navegador/correr.ps1 $(if $(filter no,$(VISUAL)),,-Visual) -Flujo
else
NAVEGADOR   := ./tests/navegador/correr.sh $(if $(filter no,$(VISUAL)),,--visual) --flujo
endif

.DEFAULT_GOAL := help
.PHONY: up-observabilidad help prepare env up down reset logs ps infra test test-api test-ml test-web test-movil test-navegador test-navegador-happy datos hooks

help: ## Lista las tareas
	@grep -hE '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  make %-20s %s\n", $$1, $$2}'

prepare: env ## Instala las herramientas fijadas en mise.toml (con mise) y crea el .env
	@if command -v mise >/dev/null 2>&1; then \
	  mise trust mise.toml && mise install; \
	else \
	  echo "mise no está instalado: instala JDK, Node y Python según mise.toml,"; \
	  echo "o usa solo Docker (make test y make up no necesitan nada más)."; \
	fi

env: ## Crea .env desde .env.example (si no existe)
	@test -f .env || cp .env.example .env
	@echo "Variables en .env"

up: env ## Levanta todo (Oracle, correo, core-api, web y móvil)
	$(COMPOSE) up -d --build

up-observabilidad: env ## [Objetivo] Todo más Prometheus (127.0.0.1:9090), Grafana (127.0.0.1:3000), Loki (logs) y el colector OTLP
	PJL_TRAZAS_HABILITADAS=true PJL_LOG_ARCHIVO=/var/pjl/registros/core-api.json $(COMPOSE) --profile observabilidad up -d --build

down: ## Detiene todo (conserva los datos)
	$(COMPOSE) --profile observabilidad --profile tls down

reset: ## Vuelve a los datos iniciales (borra los volúmenes de Oracle y del expediente)
	$(COMPOSE) down -v
	$(COMPOSE) up -d

logs: ## Sigue los registros de todos los servicios
	$(COMPOSE) logs -f

ps: ## Estado de los contenedores
	$(COMPOSE) ps

infra: env ## Solo Oracle y el buzón de correo (para desarrollar sin Compose)
	$(INFRA)

test: ## Pruebas de core-api y scoring-ml y compilación de las dos apps
	./scripts/run-tests.sh todo

test-api: ## Solo las pruebas unitarias de core-api
	./scripts/run-tests.sh api

test-ml: ## Solo las pruebas del Motor ML Scoring & RAG
	./scripts/run-tests.sh ml

test-web: ## Solo la compilación de la Web Trx
	./scripts/run-tests.sh web

test-movil: ## Solo la compilación de la App del socio
	./scripts/run-tests.sh movil

test-navegador: ## Crédito completo en navegador: los 15 flujos con ventanas (VISUAL=no: sin ellas, más rápido)
	$(NAVEGADOR) todos

test-navegador-happy: ## Crédito completo en navegador: solo A y B, con ventanas (VISUAL=no: sin ellas)
	$(NAVEGADOR) felices

datos: ## Regenera los datos de prueba (Oracle 05 y simuladores)
	python3 -I scripts/generar_datos_prueba.py

hooks: ## Activa los hooks de Git de .husky/ (pre-commit y pre-push)
	./scripts/instalar-hooks.sh

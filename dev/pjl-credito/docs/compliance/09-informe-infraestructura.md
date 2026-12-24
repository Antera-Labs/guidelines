# 09 · Informe de infraestructura (SAD §9, pp. 74–79)

## Docker y Compose

| Servicio | Imagen | Usuario | Puerto | Sondas |
|---|---|---|---|---|
| oracle | `gvenzl/oracle-free:23-slim-faststart` (o `database/Dockerfile`) | oracle | 1521 | `healthcheck.sh` |
| scoring-ml | multi-etapa Python 3.12 | 10001 | 8000 (interno) | `/salud/live`, `/salud/ready` |
| core-api | multi-etapa Gradle → JRE 21 | 10001 | 8080 | `/actuator/health/liveness`, `/readiness` |
| web-trx · app-socio | multi-etapa Node 22 → nginx-unprivileged 1.31 | 101 | 8080 (publicado 8081/8082) | `/healthz` |
| gateway / gateway-tls | nginx-unprivileged 1.31 | 101 | 8088 / 8443 (perfil `tls`) | — |
| redis | perfil `cache`, [Opcional], deshabilitado | — | 6379 interno | — |

`docker compose config -q`: OK (desarrollo y release). El job de CI «integración» levanta Oracle, scoring-ml y core-api con Compose y corre la validación y el E2E; **aún no se ha ejecutado en GitHub**.

## Kubernetes (`k8s/`, namespace `pjl-credito`)

| Objeto | Configuración |
|---|---|
| web-trx, app-socio | Deployment 2 réplicas, Service ClusterIP 80 → 8080 |
| core-api | Deployment + HPA 2–4 (CPU 70 %), ClusterIP 8080, PVC RWX `expediente`, sondas actuator, `preStop` |
| scoring-ml | Deployment + HPA 2–6 (CPU 70 %), ClusterIP 8000, `readOnlyRootFilesystem` |
| oracle | StatefulSet + ClusterIP 1521 (privado), PVC 20 Gi |
| pjl-ingress | TLS (`pjl-tls`), HSTS (la CSP la envía cada servicio), `/api` → core-api; hosts `trx.` y `socio.pjl-credito.coop` |
| Red | 6 NetworkPolicies (denegación por defecto; solo core-api → oracle:1521 y → scoring-ml:8000) |
| Disponibilidad | 4 PodDisruptionBudgets; RollingUpdate; rollback con `kubectl rollout undo` |
| Configuración | ConfigMap `core-api-config` (perfil `produccion`, URLs de integración [Objetivo], Redis false); Secret `pjl-credito-secretos` (plantilla sin valores) |

Validación: `kubectl apply --dry-run=client -k k8s/` (26 objetos) y `kubeconform -strict` 1.33 (26/26). YAML válido no es despliegue verificado: por eso se desplegó en kind (abajo). Siguen sin probar el clúster de la cooperativa, su certificado y el almacenamiento RWX.

### Despliegue real en un clúster local (segunda iteración)

Clúster **kind** v0.33.0 (nodo Kubernetes v1.37.0, un nodo en Docker Desktop de 8 GB, CNI kindnet con NetworkPolicy),
ingress-nginx controller-v1.15.1 con `ingress-nginx-tls13.yaml`, metrics-server v0.9.1. Manifiestos de `k8s/` con el
overlay `deployments/kind-local/` (imágenes locales, perfil simulador sin URLs del ESB, PVC del expediente RWO).
Secretos generados en el momento (claves aleatorias, RSA 2048 y certificado autofirmado): **nunca en Git**.
Script: `deployments/kind-local/verificar.sh`; registro completo en
[evidencias/k8s-kind-2026-12-14.log](evidencias/k8s-kind-2026-12-14.log).

| § | Qué se comprobó (con tráfico y fallos reales, no solo YAML) | Resultado |
|---|---|---|
| 1 | Namespace, web-trx 2 réplicas ClusterIP:80, app-socio 2 réplicas ClusterIP:80, core-api ClusterIP:8080, scoring-ml ClusterIP:8000, Oracle StatefulSet privado ClusterIP:1521, HPA 2–4 y 2–6, metrics-server con métricas de CPU, sin Redis | OK |
| 2 | Ingress: TLS 1.3 negociado, **TLS 1.2 rechazado**, HTTP → 308 HTTPS, HSTS, CSP, `X-Frame-Options`, `nosniff`, `/api` → core-api en ambos hosts | OK |
| 3 | NetworkPolicies aplicadas por el CNI: pod con etiqueta de core-api → oracle:1521 y scoring-ml:8000 permitido; pod sin rol → oracle, scoring-ml, core-api y web-trx **bloqueado**; scoring-ml sin salida a Oracle ni a Internet | OK |
| 4 | Autorrecuperación: pod de core-api eliminado → reemplazo listo en 21 s; proceso de scoring-ml terminado → el kubelet reinicia el contenedor y vuelve a Ready | OK |
| 5 | Rolling update de core-api con tráfico continuo: 78 peticiones, **0 respuestas no-200**; imagen inexistente → el rollout no avanza y el servicio sigue respondiendo; `rollout undo` restaura la imagen | OK |
| 6 | Oracle: se escribe una marca, se elimina `oracle-0` y vuelve sobre el **mismo PVC** con los datos (87 → 87 solicitudes, marca hallada, 0 reinicializaciones); core-api se reconecta (inicio de sesión contra la base) | OK |
| 7 | HPA bajo carga real (24 hilos de login por el Ingress + 16 hilos contra `/v1/pd`, 240 s): core-api pidió **4** réplicas (CPU ≈ 380 %/70 %) y scoring-ml **6** (≈ 280 %/70 %). En el nodo local de 8 GB, 1 pod de core-api y 2 de scoring-ml quedaron `Pending` por memoria: el HPA escaló, pero la capacidad del nodo limitó los pods listos | OK (escala), con esa limitación |
| 8 | E2E contra core-api desplegado (port-forward al Service): `flujo_sad.py` y `riesgos_sad.py`; luego crons rápidos en las réplicas reales para SD-06 y `rollout undo` | flujo 32/32; riesgos 40/40; SD-06 con 2 pods: cada tarea una vez al día (6.1 y 6.3 en pods distintos), MORA_CRITICA, provisiones Σ API = Σ Oracle |

Defectos encontrados y corregidos al desplegar: (1) Oracle no arrancaba sobre un PVC vacío (ORA-01081) → initContainer
`base-inicial` en `k8s/oracle.yaml`; (2) el overlay de kind heredaba las URLs del ESB → se retiran en el overlay;
(3) errores del propio script (conversión de rutas en Git Bash, señal a PID 1, port-forward atado a un pod
reemplazado), corregidos y documentados en el script. Tres corridas completas: 39/45 → 43/45 → **44/45**. La falla restante fue de datos de prueba: la segunda pasada de `riesgos_sad.py` no encontró un crédito apto para la novación. Se corrigió la prueba para que cree su propia operación de origen, y la repetición en kind dio 40/40 ([riesgos-k8s](evidencias/riesgos-k8s-2026-12-14.log)). Navegador real contra este despliegue: Playwright 42/42.

### Despliegue anterior (2026-12-15, cuarta iteración)

Mismo entorno, con clúster, base y secretos nuevos. Resultado: **46/46**, con E2E 32/32 y riesgos 67/67 sin omisiones ([k8s-kind](evidencias/k8s-kind-2026-12-15.log)).

Corridas anteriores de ese día, que **no cuentan como aprobadas**:

| Corrida | Resultado | Causa |
|---|---|---|
| 1 | 45/46 | Defecto del producto: la bandeja hacia el ESB dependía de la zona horaria del servidor. Corregido con UTC ([log](evidencias/k8s-kind-2026-12-15-defecto-zona-horaria.log), [bandeja-utc](evidencias/bandeja-utc-2026-12-15.log)) |
| 2 | Interrumpida en la sección 8 | Falta de memoria en el equipo |
| 3 | 45/46 | Defecto de la prueba: el ESB simulado guarda los eventos en la memoria de cada pod y se consultaba uno solo. En Oracle los tres eventos estaban publicados. Ahora la prueba reúne los de todas las réplicas ([log](evidencias/k8s-kind-2026-12-15-defecto-prueba-esb.log)) |

**Disponibilidad con una caída provocada:** se eliminó uno de los 2 pods de core-api durante una ventana de 10 minutos; 0 de 2.397 peticiones fallaron por el Ingress ([25](25-mediciones-atributos-calidad.md)).

**Memoria.** La batería completa cabe en un equipo de 16 GB (Docker con 8 GB) si la pila de Compose está detenida. Con la carga del punto 7, algunos pods pueden quedar `Pending` por falta de memoria en el nodo; el servicio sigue respondiendo.

### Verificación final (2026-12-15)

Se autorizó repetirla en un clúster kind local, aislado y desechable, con el código final. Resultado: **51/51** ([k8s-kind](evidencias/k8s-kind-2026-12-15-final.log)). El clúster se eliminó al terminar.

| Qué se pidió | Qué se comprobó |
|---|---|
| Despliegue | Todos los servicios con 2 réplicas listas, PSA `restricted`, HPA, actualización con 70 peticiones y 0 fallidas, y vuelta atrás |
| Recuperación de pods | Se eliminó un pod de cada servicio: el reemplazo estuvo listo entre 6 y 11 segundos. Es la primera vez que se prueban los cuatro |
| Persistencia | Oracle conserva sus datos tras reiniciar. El expediente es el mismo en todas las réplicas y sobrevive a eliminarlas todas (comprobación nueva) |
| Comunicación entre servicios | Solo core-api llega a Oracle y a scoring-ml. Ingress con TLS 1.3, E2E 32/32, riesgos 72/72 sin omisiones y navegador 42/42 ([navegador](evidencias/navegador-kind-2026-12-15-final.log)) |
| Disponibilidad | 10 minutos por el Ingress con un pod de core-api eliminado a la fuerza: **0 de 2.392** peticiones fallidas |

**Límites.** Es un solo nodo: no se probó la caída de una máquina. Durante la recuperación de web-trx y app-socio solo hubo tiempo para 2 y 3 consultas. Diez minutos no acreditan el 99,9 %. `verificar.sh` ahora se niega a correr si el contexto no es un clúster kind, porque elimina pods.

### Repetición tras el cambio del Ingress (2026-12-21)

El PR #18 quitó los snippets del Ingress y pasó la CSP a cada servicio, así que se repitió la verificación con clúster, base y secretos nuevos. Resultado: **60/60**, con E2E 32/32 y riesgos 108/108 sin omisiones ([k8s-kind](evidencias/k8s-kind-2026-12-21.log)). El clúster se eliminó al terminar.

| Qué se pidió | Qué se comprobó |
|---|---|
| TLS | TLS 1.3 aceptado; TLS 1.2 rechazado con la alerta `protocol version` del servidor. HSTS y CSP en `/` y en `/api`, con el controlador sin snippets |
| Enrutamiento | `/api` → core-api en `trx.` y en `socio.` |
| Red interna | Un pod sin rol, uno con etiqueta `web-trx` y scoring-ml no llegan a oracle:1521; uno con etiqueta `core-api` sí. Control negativo: sin las políticas, el 1521 queda abierto y el script lo detecta |

Hubo dos corridas no aprobadas antes (4 y 2 fallas). Ninguna falla fue de TLS ni de las NetworkPolicies:

| Causa | Corrección |
|---|---|
| Producto: scoring-ml rechazaba conexiones al apagarse un pod (3 en 4 eliminaciones) | `preStop` de 10 s en `k8s/scoring-ml.yaml`, como core-api: 0 fallidas |
| Simulador: el buró y la central leen a la vez el mismo registro de `JsonSlurper`, que no admite lecturas simultáneas; a veces daba 502. No afecta a producción | `JsonSlurperClassic` y `SimuladorConcurrenciaTest` |
| Prueba: la carga del HPA arrancaba con un 503 tras eliminar todas las réplicas, y el E2E podía usar una réplica que se apagaba | `verificar.sh` espera a que el servicio responda y a que core-api vuelva a 2 réplicas |
| Prueba: en kind no hay SMTP, y core-api anula el enlace de desbloqueo que no pudo enviar | `riesgos_sad.py --sin-correo` lo comprueba |

**Límites.** Certificado autofirmado y un solo nodo. Las políticas reconocen a core-api por su etiqueta: quien pueda crear pods en `pjl-credito` puede ponérsela, y eso lo limita el RBAC del clúster institucional.

## IaC [Objetivo]

`iac/terraform/main.tf` (ResourceQuota, LimitRange) e `iac/ansible/oracle-institucional.yml`: **validados**
(Terraform 1.13.5 `fmt` y `validate` Success; Ansible core 2.19.15 `--syntax-check` y `ansible-lint` perfil production,
tras corregir un nombre de variable no ASCII y declarar `ansible.posix` en `requirements.yml`), **sin aplicar**:
aprovisionar tiene costos y requiere credenciales institucionales ([evidencias/iac-validacion-2026-12-14.log](evidencias/iac-validacion-2026-12-14.log)).

## Integraciones y plataforma [Objetivo]

ESB, MQ, API Manager, Identity Server, BPMN y WAF no existen; core-api apunta a URLs configurables (hoy los simuladores de `/sim/**`, solo en desarrollo y UAT). Lo preparado (adaptadores con reintentos, IdP opcional, verificación de TDE) está en [14](14-preparacion-arquitectura-objetivo.md).

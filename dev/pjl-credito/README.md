# PJL Crédito · Cooperativa de Ahorro y Crédito Padre Julián Lorente

Sistema de crédito que digitaliza el **Value Stream de 6 etapas** del SAD v2.1.0 de Antera Labs (CU-01 a CU-06): desde la solicitud hasta la cobranza, con un motor de scoring híbrido explicable (con ambas fuentes, PD maestra = 0,60 × PD interna + 0,40 × PD del buró) y la autorización LOPDP.

> **Estado de conformidad con el SAD v2.1.0:** [docs/compliance/12-informe-cumplimiento-final.md](docs/compliance/12-informe-cumplimiento-final.md) (tres porcentajes separados: prototipo, preparación de la arquitectura objetivo y conformidad documental). Lo que es **[Objetivo]** (ESB, SSO/LDAP, app nativa, Terraform, despliegue K8s real) está preparado como contrato o configuración, pero no operativo.

| Pieza | Tecnología | Para quién | Ruta |
|---|---|---|---|
| **Web Trx** | Angular 22 (standalone, signals) | Personal: asesores, analistas, riesgo, comité, operaciones, cartera y cobranza | `web-trx` |
| **App del socio** | React 19 + Vite, PWA instalable | Socios: solicitar, seguir, aceptar y pagar | `app-socio` |
| **core-api** | Groovy 5 + Spring Boot 4.1 (BCE; el SAD fija 3.5: ver [ADR-0007](docs/adr/0007-spring-boot-4-por-seguridad.md)) | API REST `/api/v1` para las dos apps | `core-api` |
| **scoring-ml** | Python 3.12 · FastAPI · XGBoost + RAG TF-IDF | Motor ML Scoring & RAG (solo lo llama core-api) | `scoring-ml` |
| **Base de datos** | Oracle 23, esquema `SCORE_PJL`: 29 tablas, 12 vistas, `PKG_CREDITO` | Transacciones del crédito | `database` |
| **Reverse proxy** | nginx sin root (CSP, TLS 1.3) | Equivalente local del Ingress `pjl-ingress` | `nginx` |
| **Kubernetes** | Kustomize, namespace `pjl-credito` | Manifiestos validados y desplegados en un clúster kind local (`deployments/kind-local`); no en el clúster institucional | `k8s` |

Las dos apps son responsivas en teléfono, tablet y PC y usan la paleta del logo (`#16588E`, `#F5B500`, `#0E3A60`, `#1A212D`) con Manrope. El sistema visual está en [DESIGN.md](DESIGN.md).

## Inicio rápido

Solo hace falta Docker con Compose. Oracle Free necesita unos 2 GB de RAM.

```bash
cd dev/pjl-credito        # todos los comandos se ejecutan desde la raíz del proyecto
make up
```

| Qué | Dirección |
|---|---|
| Web Trx (personal) | http://localhost:8081 |
| App del socio | http://localhost:8082 |
| API (estado) | http://localhost:8080/actuator/health |
| Gateway por host (como el Ingress) | http://trx.localhost:8088 · http://socio.localhost:8088 |
| Buzón de correo (Mailpit) | http://localhost:8025 |

Entra como `pespinosa` en la web o `1145525752` en la app; la clave de todas las cuentas demo es `Pjl.2026` (ver [Cuentas de demostración](#cuentas-de-demostración-clave-pjl2026)). Para contribuir, lee [CONTRIBUTION.md](CONTRIBUTION.md).

## Arquitectura (según el boceto de la reunión)

Este prototipo implementa el SAD de Antera Labs ([docs/DAS.md](../../docs/DAS.md)): el **Value Stream** de 6 etapas (CU-01 a CU-06) con el patrón **Borde-Control-Entidad (BCE)** en `core-api` (`frontera` = borde, `control` = control, `entidad` = entidad). Lo que existe aquí y lo que el SAD deja como arquitectura objetivo está en las secciones [8 (implementación)](../../docs/DAS.md#8-vista-de-implementación) y [9 (despliegue)](../../docs/DAS.md#9-vista-de-despliegue) del DAS; la correspondencia capa → ruta está en la [§8.6](../../docs/DAS.md#86-correspondencia-con-el-prototipo-uat-devpjl-credito) y la topología de este prototipo, en la [§9.4](../../docs/DAS.md#94-topología-del-prototipo-uat).

```mermaid
flowchart LR
  subgraph Clientes
    W[Web Trx · Angular]
    M[App del socio · React PWA]
  end
  W -- /api --> API
  M -- /api --> API
  subgraph API[core-api · Groovy]
    F[frontera REST] --> C[control: motor de scoring y Value Stream] --> E[entidad: vistas y PKG_CREDITO]
  end
  E -- "transacciones (JDBC)" --> DB[(Oracle\nSCORE_PJL)]
  C -- "PD y explicación (3 s, con respaldo GLM)" --> ML[scoring-ml · Python\nXGBoost + RAG]
  C -- "API REST" --> CORE[Core bancario\nsocios, cuentas, historial]
  C -- "información" --> NUBE[Nube privada\nproductos, tarifario, agencias,\navisos, expediente digital]
  C -- "con consentimiento LOPDP" --> EXT[Buró · SB/SEPS · Registro Civil\nlistas UAFE/OFAC/ONU]
```

Reglas que pidió la cooperativa, y cómo se cumplen:

1. **Las vistas consumen de la base de datos.** Toda lectura del proceso sale de vistas Oracle, las «Listas SQL controladas» del SAD (`V_BANDEJA_SOLICITUDES`, `V_EXPEDIENTE_SOLICITUD`, `V_KPI_ETAPAS`, `V_INDICADORES`, `V_CARTERA`, `V_TABLA_AMORTIZACION`, `V_PROVISIONES_RESUMEN`, `V_LINEA_TIEMPO`, `V_TARIFARIO`) y las listas que nombra el SAD (`LST_SOCIOS`, `LST_CARTERA_ACTIVA`, `LST_MORA_4M`) en el esquema `SCORE_PJL`. La base trae datos de prueba.
2. **La API consume del core de la empresa.** `CoreBancarioCliente` obtiene socios, cuentas, saldos e historial interno (etapa 2.1), acredita los desembolsos (5.3) y debita los pagos hechos desde la app.
3. **Web y móvil: la información viene de la nube privada; las transacciones, de la base.** `/api/v1/info/**` (productos, tarifario publicado, simulador, agencias, avisos) lee de la nube privada con caché. Todo cambio de estado (solicitudes, consentimientos, evaluaciones, decisiones, desembolsos, pagos, cobranza, provisiones) se escribe en Oracle; las operaciones de dinero pasan por `PKG_CREDITO`.
4. **Oracle 23 relacional (`SCORE_PJL`):** 29 tablas con restricciones, columnas virtuales (totales patrimoniales, `nombres_completos` y pérdida esperada), claves primarias `GENERATED BY DEFAULT AS IDENTITY`, 12 vistas `V_*` del SAD más 3 `LST_*`, y el paquete `PKG_CREDITO` (desembolso con desgravamen, legalización del pagaré, provisiones PD×LGD×EAD).
5. **Nube privada:** contenido informativo y repositorio del expediente digital (los documentos subidos en la etapa 1.3).
6. **Metodología de la cooperativa:** el motor aplica el módulo «Scoring, Pricing RAROC v15.0 KISS TNA» (capacidad con piso INEC, 5 C's, PD maestra 60/40, pricing RAROC y veredicto maestro) y el «Nanocrédito Digital v2» (producto 25, niveles Oro/Plata/Bronce con parámetros en Oracle). Sin historial se aplican primero los filtros y solo quien los supera pasa a verificación. KISS usa la PD interna y el Nanocrédito queda sin PD ni categoría ([ADR 0008](docs/adr/0008-socio-sin-historial-buro.md)). En KISS la PD interna la da un XGBoost entrenado con el consolidado de préstamos de la cooperativa (servicio `scoring-ml`) y, si no responde, el GLM v15. Ningún LLM decide: el RAG solo cita políticas.
7. **Evaluación asíncrona (CU-02 → CU-03):** las consultas externas corren en paralelo (`CompletableFuture`), y el evento `DatosConsolidados` dispara la evaluación después del commit. Es idempotente, y el programador recupera las que quedaron pendientes. CU-03, el monitoreo (6.1) y las provisiones (6.3) no tienen endpoint público. Detalle en [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md#motor-de-evaluación-metodología-kiss-glm-v150-de-la-cooperativa).

Detalle por etapa, endpoints y tablas, y la trazabilidad CU ↔ subetapa ↔ SD ↔ endpoint ↔ tabla: [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md).

## Levantar todo con Docker

```bash
make up
```

`make up` crea `.env` desde `.env.example` (si no existe), construye las imágenes y levanta Oracle, Mailpit, scoring-ml, core-api, la Web Trx, la App del socio y el gateway. Sin `make`, los mismos pasos son:

```bash
cp .env.example .env
docker compose -f docker-compose.yml up -d --build
```

La primera vez, Oracle crea el esquema y carga los datos de prueba (1–2 minutos). La App del socio se puede instalar como app en Chrome o Android, y en Mailpit llegan los correos de «¿Olvidaste tu clave?».

| Servicio | Puerto | Nota |
|---|---|---|
| `oracle` | `1521` (`FREEPDB1`, usuario `SCORE_PJL`) | En Kubernetes es privado (ClusterIP); aquí se publica solo para desarrollo |
| `correo` | `8025` (web), `1025` (SMTP) | Mailpit |
| `scoring-ml` | interno `8000` | Sin puerto publicado: solo lo llama core-api |
| `core-api` | `8080` | Perfil `simulador` por defecto (dev/UAT) |
| `web-trx` · `app-socio` | `8081` · `8082` | nginx sin root, escucha en `8080` dentro del contenedor |
| `gateway` | `8088` | Enrutamiento por host, como `pjl-ingress` |
| `gateway-tls` | `8443` | Perfil `tls`: TLS 1.3 con los certificados de `nginx/certs` |
| `redis` | interno `6379` | Perfil `cache`, **[Opcional]** y deshabilitado: el sistema funciona sin él |

Las variables (claves, perfil, SMTP) se leen de `.env`, que Git ignora; la plantilla es `.env.example`.

### Tareas del día a día

`make help` las lista. Con [mise](https://mise.jdx.dev) también existen como `mise run <tarea>`, y en VS Code como *Terminal → Ejecutar tarea* (`.vscode/tasks.json`).

| Comando | Qué hace |
|---|---|
| `make up` | Construye y levanta todo |
| `make ps` | Estado de los contenedores |
| `make logs` | Sigue los registros de todos los servicios |
| `make down` | Detiene todo y conserva los datos |
| `make reset` | Vuelve a los datos iniciales (borra los volúmenes de Oracle y del expediente) |
| `make infra` | Solo Oracle y Mailpit, para desarrollar sin Compose |
| `make env` | Crea `.env` si no existe |
| `make test` | Pruebas de core-api y compilación de producción de las dos apps |
| `make test-api` · `make test-web` · `make test-movil` | Cada parte por separado |
| `make datos` | Regenera los datos de prueba |
| `make prepare` | Instala con mise el JDK, Node y Python fijados, y crea el `.env` |
| `make hooks` | Activa los hooks de Git de `.husky/` |

### Cuentas de demostración (clave `Pjl.2026`)

| Usuario | Actor del SAD | Rol | Para probar |
|---|---|---|---|
| `dmaldonado` | AsesorNegocios | `ASESOR` | Nueva solicitud (formulario de 8 pasos), KYC, documentos |
| `pespinosa` | AnalistaCreditoDatos | `ANALISTA` | Motor de evaluación, ajuste de condiciones |
| `mvaldivieso` | AnalistaRiesgoCrediticio | `RIESGO` | Motor, monitoreo y provisiones |
| `ccarrion` | ComiteCreditoJefeCredito | `COMITE` | Resolución de casos en zona gris y montos altos |
| `lburneo` | OficialOperaciones | `OPERACIONES` | Formalización y desembolso |
| `rceli` / `ajaramillo` | AnalistaCarteraRiesgos / GestorCobranza | `CARTERA` / `COBRANZA` | Alertas, gestiones de cobranza, visitas en domicilio, provisiones |
| `mcuenca` | JefeAgencia | `JEFE_AGENCIA` | Legalización del pagaré tras el desembolso (CU-05) |
| `gcorrea` | Oficial de cumplimiento | `CUMPLIMIENTO` | Solicitudes bloqueadas por PLA/FT |
| `admin` | — | `ADMIN` | Todo |
| `1145525752` | SocioSolicitante (socia María Fernanda, app) | `SOCIO` | Aceptar su oferta, pagar su cuota, solicitar otro crédito |

Las pantallas de ingreso muestran estas cuentas solo cuando el backend corre con el perfil `simulador`.

### Recorrido sugerido

1. **Web Trx** como `pespinosa`: el panel muestra cuántas solicitudes hay en cada una de las 6 etapas. Abre la *Bandeja* en la etapa 2, entra a un expediente y pulsa **Validar datos internos** y luego **Validar datos externos y calcular el score** (SD-02 y SD-03). Verás el score, los filtros, la capacidad de pago, los factores que explican el resultado y el dictamen. Si sale *sujeto a verificación*, **Derivar al comité**; si sale aprobado, define las condiciones.
2. Como `ccarrion`: en *Comité de crédito* resuelve un caso con su acta. Si lo aprueba, el analista define las condiciones y la oferta llega al socio.
3. **App del socio** como `1145525752`: el arco muestra la etapa 5. Toca **Revisa y acepta tu oferta**; ahí también puedes rechazarla, y la solicitud queda *Desistida*.
4. Web Trx como `lburneo`: en ese expediente **valida el expediente**, registra el tipo de operación (nueva, novación, refinanciamiento o reestructuración), las firmas y los pendientes de garantía, y pulsa **Desembolsar** (se descuenta el seguro de desgravamen). El dinero se acredita en la cuenta del core. Luego, como `mcuenca`, **legaliza el pagaré**.
5. En la app: **Pagar cuota** debita la cuenta de ahorros y registra el pago en Oracle.
6. Como `rceli`: en un crédito en mora, **Asignar a cobranza** a un gestor. Como `ajaramillo`: ejecuta esa gestión. El monitoreo (6.1) y las provisiones (6.3) corren solos cada madrugada en una sola réplica (candado en Oracle); no tienen botón ni endpoint (SAD Tabla 7.3).
7. Desde la app, **Solicitar** crea una solicitud nueva: firmas la autorización LOPDP (si ya tienes una vigente, la app la muestra y no la pide otra vez) y declaras la licitud de los fondos, verificas tus datos contra el Registro Civil, subes los documentos y la envías al motor.

## Desarrollo con recarga en caliente

Hay tres formas de trabajar; elige una.

**1. Solo Docker.** No instala nada en tu equipo: `make up` para usar el sistema y `make test` para probar. No sirve para recarga en caliente.

**2. Herramientas locales.** Con JDK 21, Node 22 y Python 3 instalados (`make prepare` los instala con mise, según `mise.toml`):

```bash
make infra                                          # Oracle y Mailpit en Docker
cd core-api && ./gradlew bootRun       # API en :8080 (perfil "simulador" por defecto)
cd web-trx && npm install && npx ng serve       # Web Trx en http://localhost:4200 (proxy de /api a :8080)
cd app-socio && npm install && npm run dev      # App del socio en http://localhost:5173 (proxy de /api a :8080)
```

Cada servidor va en su propia terminal. En VS Code, `pjl-credito.code-workspace` abre la raíz y cada app como carpeta propia, de modo que también funciona el `ng serve` de `web-trx/.vscode`.

**3. Dev Container.** En VS Code: *Dev Containers: Reabrir en contenedor* (o GitHub Codespaces). Levanta Oracle y Mailpit de `docker-compose.yml` más un contenedor `dev` con JDK 21, Gradle 8.14.3, Node 22 y Python 3. `.devcontainer/scripts/post-create.sh` instala las dependencias de las dos apps y de core-api. Dentro, core-api ya apunta a `oracle:1521` y `correo:1025`, y se reenvían los puertos 4200, 5173, 8080, 8025 y 1521. Los comandos son los de la opción 2, sin `make infra`. La primera creación tarda unos 15 minutos (descarga Gradle y las dependencias); las siguientes son inmediatas.

## Herramientas y versiones

Las versiones se fijan en dos archivos, como en el monorepo de referencia:

- **`mise.toml`**: runtimes y tareas.
- **`.config/herramientas.json`**: manifiesto de herramientas, en el formato de `dotnet-tools.json` (`version`, `isRoot`, `tools`).

| Herramienta | Versión | Fijada en |
|---|---|---|
| JDK | 21 (Temurin) | `mise.toml` · `core-api/Dockerfile` |
| Gradle | 8.14.3 | `.config/herramientas.json` · wrapper de core-api · imagen `gradle:8.14.3-jdk21` |
| Node | 22 | `mise.toml` · `.config/herramientas.json` · imagen `node:22-alpine` de las dos apps |
| npm | 10.9.9 | `.config/herramientas.json` · `packageManager` de `web-trx/package.json` |
| Python | 3 | `mise.toml` (generador de datos y resumen de pruebas) |
| Oracle | Free 23 (`gvenzl/oracle-free:23-slim-faststart`) | `docker-compose.yml` |
| Mailpit | v1.21 | `docker-compose.yml` |

Si cambias una versión en su origen (Dockerfile, wrapper o `package.json`), actualiza también `mise.toml` y `.config/herramientas.json`. `scripts/run-tests.sh` se detiene y dice qué no coincide.

## Pruebas y calidad

```bash
make test        # pruebas de core-api y de scoring-ml + compilación de producción de la Web Trx y la App del socio
make test-api    # solo las pruebas del motor de scoring y de la validación de cédula
make test-ml     # solo las pruebas del Motor ML Scoring & RAG (pytest)
```

`scripts/run-tests.sh` hace tres cosas:

1. Verifica el contrato de herramientas (sección anterior).
2. Usa JDK 21 y Node 22 locales si coinciden con `mise.toml`; si no, corre lo mismo en Docker con las imágenes del manifiesto. No deja `node_modules` ni archivos de root en el repo.
3. Resume el resultado (por ejemplo, `6 pruebas · 0 fallos`).

Las pruebas de core-api viven en `tests/core-api`, fuera del código de runtime, y `build.gradle` las toma desde ahí. Las de scoring-ml, en `tests/scoring-ml` (pytest; en Docker `python:3.12-slim` si no hay las librerías en local).

**Hooks de Git** (opcionales: `make hooks`; se deshacen con `git config --unset core.hooksPath`):

- `pre-commit` bloquea los `.env` reales, exige que las copias de `tokens.css` sean idénticas a `assets/tokens.css` y valida el Compose si cambió.
- `pre-push` corre las pruebas de core-api si el push trae cambios del proyecto.

Solo actúan sobre archivos de `pjl-credito`, así que no molestan al resto del repositorio. `make hooks` no pisa un `core.hooksPath` que ya exista.

**Pruebas E2E (CU-01 a CU-06):** con el sistema levantado, `python3 -I tests/e2e/flujo_sad.py --api http://localhost:8080` recorre 32 comprobaciones contra Oracle real y los simuladores: 401/403, LOPDP 403, 60/40, idempotencia, comité con acta, desembolso concurrente, legalización, bloqueo PLA/FT, desistimiento y Nanocrédito.

**Pruebas de riesgo:** `tests/e2e/riesgos_sad.py` comprueba en Oracle, no solo con códigos HTTP. Cubre autorización vertical y horizontal (IDOR → 404), cobranza CU-6.2, novación CU-5.2, concurrencia, respaldo GLM con scoring-ml caído, caída y recuperación de SD-03, y el programador SD-06 con réplicas. Para la conexión a Oracle necesita `PJL_E2E_ORACLE_CONEXION`. **Navegador real:** `tests/navegador/` (Playwright). **Kubernetes real:** `deployments/kind-local/`. **Rendimiento experimental:** `tests/rendimiento/medir_latencia.py` (percentiles; no mide los ASR institucionales).

**Integración continua:** los workflows del monorepo (`.github/workflows/` en la raíz) corren las pruebas, CodeNarc, CodeQL, la sincronía del contrato OpenAPI, `kubeconform` sobre `k8s/`, una integración con Oracle + E2E en Compose y Trivy sobre las imágenes del release. `.github/workflows/build-test.yml` de esta carpeta solo corre cuando `pjl-credito` es la raíz de su propio repo.

**Probar la API a mano:** `_httpclients/core-api/` tiene peticiones de solo lectura para REST Client (`auth.http`, `web-trx.http`, `movil.http` e `info.http`). Cada archivo hace su propio ingreso y reutiliza el token. El entorno se elige abajo a la derecha en VS Code: `core-api` (:8080 directo), `web-nginx` (:8081) o `movil-nginx` (:8082), definidos en `.vscode/settings.json`.

## Estructura

Sigue la Tabla 8.1b del SAD v2.1.0:

```text
pjl-credito/
├── web-trx/            Web Trx · Angular 22 (CU-01…CU-06, carga diferida, guardas RBAC, interceptor JWT)
├── app-socio/          App del socio · React 19 PWA
├── app-nativa/         [Objetivo] App nativa React Native (almacén seguro, Certificate Pinning; no se compila aquí)
├── core-api/           Groovy 5 · Spring Boot 4.1 (ADR-0007) · BCE: frontera/ control/ entidad/ integracion/ simulador/
├── scoring-ml/         Python · FastAPI · XGBoost + RAG TF-IDF (puerto 8000)
├── nginx/              gateway por host, CSP, TLS 1.3 (equivalente local de pjl-ingress)
├── k8s/                Kustomize: namespace pjl-credito, Deployments, HPA, Ingress, NetworkPolicies, PDB
├── database/           Oracle 23 · 01_esquema … 05_datos_prueba, init/, migraciones/ (con rollback y validación), Dockerfile
├── docs/               openapi-v1.yaml · ARQUITECTURA.md · adr/ · compliance/
├── shared/contracts/   @pjl/shared-contracts (tipos TS de la API y contratos [Objetivo] de la app nativa)
├── iac/                [Objetivo] Terraform, Ansible, TDE, API Manager, BPMN, WAF y observabilidad (verificados en local, sin aplicar)
├── tests/              core-api/ (JUnit) · scoring-ml/ (pytest) · e2e/ (flujo_sad, riesgos_sad) · navegador/ · database/ · rendimiento/
├── deployments/release/   Compose del release (imágenes de GHCR, sin compilar)
├── scripts/            run-tests.sh, generadores de datos y contratos, hooks
├── docker-compose.yml  entorno de desarrollo/UAT completo
└── Makefile · mise.toml · .config/ · .devcontainer/ · .husky/ · .vscode/ · _httpclients/
```

| Ruta | Finalidad |
|---|---|
| `core-api/` | `frontera/` controladores (`/api/v1/**`) · `control/` MotorScoring (KISS GLM v15), MotorNanocredito, EvaluacionServicio (evento `DatosConsolidados`), Programador con candado distribuido · `entidad/` vistas `V_*` y `PKG_CREDITO` · `integracion/` core bancario, externos y nube privada · `simulador/` perfil `simulador` (dev/UAT; se niega a arrancar con `PJL_ENTORNO=produccion`). |
| `scoring-ml/` | `pjl_scoring/` (variables, XGBoost, RAG, API con `/salud/live`, `/salud/ready`, `/v1/pd`, `/v1/explicacion`), `entrenamiento/`, `conocimiento/` (políticas para el RAG), `modelos/` (modelo real, fuera de git). |
| `database/` | 01 esquema · 02 catálogos (incluye los parámetros del producto 25) · 03 `PKG_CREDITO` · 04 vistas · 05 datos de prueba. `migraciones/README.md` explica el orden, el respaldo y el rollback. |
| `k8s/` | Ver [k8s/README.md](k8s/README.md). `kubectl apply --dry-run=client -k k8s/` y `kubeconform` validan el YAML; no hay clúster de la cooperativa desplegado. |
| `docs/compliance/` | Auditoría, matriz de trazabilidad (CSV), plan, informes de pruebas, seguridad e infraestructura, bloqueos y el informe final. |
| `docs/adr/` | Decisiones de arquitectura (Oracle único, PD híbrida, evaluación asíncrona, simuladores, Redis opcional, K8s). |
| `scripts/generar_contratos.py` | Genera `docs/openapi-v1.yaml` y los tipos de `@pjl/shared-contracts`, y los copia a las dos apps. `run-tests.sh` y el CI lo ejecutan con `--verificar`. |
| `scripts/generar_datos_prueba.py` | Escribe `database/05_datos_prueba.sql` y los JSON de los simuladores desde una misma semilla. |
| `assets/tokens.css` | Fuente única de los tokens de diseño; se copia a `web-trx/src/styles/` y `app-socio/src/estilos/`. |

## Datos de prueba

Son **sintéticos**: 60 socios del sur del Ecuador con cédulas válidas, 80 solicitudes repartidas en las 6 etapas, 40 créditos con pagos, mora temprana, judicial y cancelados, alertas, gestiones y provisiones. Se regeneran con:

```bash
make datos      # = python3 -I scripts/generar_datos_prueba.py
```

El generador escribe `05_datos_prueba.sql` y, desde la misma semilla, los datos de los simuladores (core, buró y nube privada), para que todo cuadre. **El tarifario se transcribió de la foto de la hoja de tasas**: hay que validar cada cifra con la cooperativa antes de usarlo en producción.

## Recuperar la clave (personal)

En el ingreso, **¿Olvidaste tu clave?** pide el usuario y envía por SMTP un enlace a `tb_usuario.correo`. El enlace lleva un token de 256 bits en el fragmento (`/restablecer#token=…`), vence en 30 minutos y sirve una sola vez; la base guarda solo su SHA-256 (`tb_recuperacion_clave`). La respuesta es la misma exista o no la cuenta, hay un límite de 3 enlaces por usuario y 10 pedidos por IP cada 15 minutos (contados en Oracle, valen entre réplicas), la nueva clave pide 10 caracteres con letras y números sin contener el usuario, y al cambiarla llega un aviso al correo. Todo queda en `tb_auditoria`, también abrir el enlace y los intentos con uno vencido o usado.

En desarrollo los correos llegan a Mailpit (http://localhost:8025). Las cuentas demo tienen correos `usuario@pjl-credito.test`.

## Seguridad y LOPDP

Detalle y estado de cada control: [docs/compliance/08-informe-seguridad.md](docs/compliance/08-informe-seguridad.md).

- JWT RS256 sin estado (SAD §12.1) y roles verificados en cada endpoint (`@PreAuthorize`), más autorización por recurso: el socio solo ve sus propios datos. Con el perfil `simulador` y sin claves, core-api genera un par RSA temporal al arrancar.
- Sin una autorización LOPDP vigente no se crea la solicitud (**403**) ni se consulta el buró; la base lo exige además con la FK `tb_consulta_externa.id_consentimiento`. El socio puede revocarla desde su perfil.
- Coincidencia en listas PLA/FT: **422**, solicitud `BLOQUEADA` y derivada a Cumplimiento. Al socio no se le revela la lista.
- Bitácora en `tb_auditoria`, cédulas enmascaradas en el expediente y la app del socio, y hash SHA-256 de cada documento.
- Claves en BCrypt: las PBKDF2 heredadas se vuelven a cifrar con BCrypt al iniciar sesión (`DelegatingPasswordEncoder`). CSP y cabeceras en el nginx de cada app y en core-api; HSTS en el Ingress; CORS restringido; contenedores sin root.
- **[Objetivo]** SSO/LDAP/SAML2/MFA, WAF, TDE y logs inmutables: preparados como configuración y documentación, no operativos.

## Para pasar a producción

Las variables siguientes van en el gestor de secretos del entorno (en Kubernetes, el Secret `pjl-credito-secretos`: plantilla en `k8s/secretos.ejemplo.env`).

- `SPRING_PROFILES_ACTIVE=produccion`, `PJL_ENTORNO=produccion` y `PJL_CORE_URL`, `PJL_EXTERNOS_URL` y `PJL_NUBE_URL` apuntando a los sistemas reales (o al ESB). Sin el perfil `simulador` desaparecen `/sim/**` y `/auth/demo`; si alguien activa ese perfil en producción, core-api no arranca.
- `PJL_JWT_CLAVE_PRIVADA` (PKCS#8) y `PJL_JWT_CLAVE_PUBLICA` (X.509) de 2048 bits o más (en `deployments/release/release.env.example` está cómo generarlas), TLS 1.3 en el Ingress y credenciales de Oracle desde un gestor de secretos.
- Base nueva: ejecutar `database/01…04` con el DBA (el `05` es solo de prueba). Base existente: seguir [database/migraciones/README.md](database/migraciones/README.md) (respaldo, `2026-12-14_sad_v2_1_0.sql`, `03`, `04`, validación; rollback disponible).
- Correo saliente con el SMTP de la cooperativa: `PJL_SMTP_HOST`, `PJL_SMTP_PORT`, `PJL_SMTP_USUARIO`, `PJL_SMTP_CLAVE`, `PJL_SMTP_AUTH=true`, `PJL_SMTP_TLS=true`, `PJL_CORREO_REMITENTE`, `PJL_WEB_URL` (web del personal) y `PJL_APP_URL` (app del socio, para el enlace que quita un bloqueo).
- El `Programador` ejecuta el monitoreo a las 02:00 y las provisiones a las 02:30 (hora de Guayaquil). Con varias réplicas (HPA 2–4) solo una lo ejecuta cada día: candado `SELECT … FOR UPDATE SKIP LOCKED` sobre `tb_subetapa` (`ultima_ejecucion`, `ejecutado_por`).
- Parámetros institucionales pendientes antes de producción: antigüedad mínima del Nanocrédito, tasa del seguro de desgravamen y componentes completos del RAROC ([docs/compliance/10-dependencias-y-bloqueos.md](docs/compliance/10-dependencias-y-bloqueos.md)).
- Pendiente de integrar con proveedores reales: Registro Civil, firma electrónica del contrato y el pagaré, y notificaciones al socio.

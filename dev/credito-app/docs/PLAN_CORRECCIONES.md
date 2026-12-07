# Plan de correcciones · credito-app

**Base revisada:** rama `refactor/credito-app-neutro` @ `810588b`. El commit `main @ 8534b53` que cita el documento de arquitectura no está en el clon local, pero las líneas citadas coinciden con este código.
**Fuentes:**

1. Auditoría de discrepancias entre capas.
2. Documento *Correcciones de arquitectura · credito-app* (T01–T17), validado línea por línea contra el código (ver [Anexo A](#anexo-a--validación-del-documento-de-arquitectura)).

**Fecha:** 07/12/2026

Las rutas son relativas a `dev/credito-app/`. Ruta corta del backend: `BE = src/Services/core-api/src/main/groovy/com/plataforma/credito`.

**Prioridad:** 🔴 P0 = puede perder o duplicar dinero · 🟠 P1 = seguridad o cumplimiento · 🟡 P2 = deuda de diseño · 🔵 P3 = mejora.
**IDs:** `C`, `A`, `M` y `B` vienen de la auditoría de discrepancias; `T` viene del documento de arquitectura.

**Convenciones** (`CONTRIBUTING.md`): rama `<tipo>/<descripcion>` desde `staging`, título de PR en Conventional Commit y fusión con *squash*. Cada corrección llega con sus pruebas.

---

## Resumen

| Bloque | Objetivo | Tareas | Ramas |
|---|---|---|:---:|
| [1 · Dinero y estados](#bloque-1--dinero-y-estados-p0) | Que ningún flujo pierda, duplique ni desembolse dinero fuera de política | T03, T01, T02, C1, C2 + pruebas | 5 |
| [2 · Seguridad y cumplimiento](#bloque-2--seguridad-y-cumplimiento-p1) | Cerrar accesos, credenciales y datos engañosos al usuario | A2+T07, A1, T05, M4, T06, A3, A4, A5, T04, T08 | 9 |
| [3 · Diseño y consistencia](#bloque-3--diseño-y-consistencia-p2) | Una sola fuente de verdad para reglas, cálculos y contratos | M1, M2, M3, M6, M7, T09, T10, T11, T12, T13 | 10 |
| [4 · Mejoras](#bloque-4--mejoras-p3) | Operación, limpieza y detalles | T14, T15, T16, T17, B1, B2, B3 | 4 |

---

## Bloque 1 · Dinero y estados (P0)

**Orden interno:** T03 → T01 → T02 → C1 → C2. T01 y T02 dependen del patrón de transacciones cortas que introduce T03.

### 🔴 T03 · Sacar las llamadas externas de las transacciones con bloqueo
**Rama:** `fix/transacciones-cortas` · **PR:** `fix(core-api): transacciones cortas sin llamadas externas`

Hoy `procesar` bloquea la solicitud (`FOR UPDATE`) y llama al core y al buró con la conexión abierta, con hasta 8 s por llamada y un pool de 10 conexiones. Unas pocas evaluaciones simultáneas con un buró lento dejan a toda la API sin conexiones.

**Backend**
- [x] Separar en tres partes (lectura y validación → llamadas externas sin transacción → transacción corta que bloquea, vuelve a verificar el estado y guarda; si el estado cambió, 409) estos métodos:
  - `SolicitudServicio.validarIdentidad`: `externos.registroCivil`, `externos.biometria` y `externos.listasRestrictivas`.
  - `SolicitudServicio.registrarDocumento`: `nube.guardarDocumento`.
  - `SolicitudServicio.procesar`: `core.socio`, `externos.buro` y `externos.centralRiesgos`.
  - `SolicitudServicio.desembolsar`: `core.socio` y `core.acreditar` (se completa en T01).
  - `CarteraServicio.pagar` (`BE/control/Servicios.groovy`): `core.socio`, `core.debitar` y `core.acreditar` (se completa en T02).
- [x] Mover `@Transactional` a métodos privados de persistencia o usar `TransactionTemplate`.
- [x] No "resolverlo" subiendo `maximum-pool-size`.

**Criterios de aceptación**
- Una prueba falla si `TransactionSynchronizationManager.isActualTransactionActive()` es verdadero dentro de `ClienteHttp.llamar`.
- Con el buró respondiendo en 7 s y 20 evaluaciones en paralelo, `/actuator/health` y el resto de la API siguen respondiendo.

### 🔴 T01 · Desembolso idempotente y sin escritura doble
**Rama:** `fix/desembolso-idempotente` · **PR:** `fix(core-api): desembolso idempotente con conciliación`

Hoy, si el core acredita pero tarda más de 8 s, o si falla el commit después de acreditar, el dinero queda en la cuenta del socio sin crédito registrado. Un reintento genera otro `numeroOperacion` y acredita de nuevo. Además, el método usa `repo.cabecera` en lugar de `repo.bloquear`.

**Base de datos**
- [x] Agregar `DESEMBOLSANDO` a `ck_sol_estado` (`01_esquema.sql`) y una columna para la clave de idempotencia del desembolso.
- [x] Crear la migración en `src/Database/migraciones/`.

**Backend** (`BE/control/SolicitudServicio.groovy`, `desembolsar`)
- [x] **Paso 1, transacción corta:** `repo.bloquear(id)`, verificar `APROBADA`, guardar la clave `DES-<id>-<aleatorio>` y pasar a `DESEMBOLSANDO`. *(Clave nueva por intento y no `DES-<id>` fija: si el core rechaza y luego se reintenta, una referencia ya usada no debe devolver la operación anterior.)*
- [x] **Paso 2, sin transacción:** `core.acreditar(cuenta, monto, clave)`.
- [x] **Paso 3, transacción corta:** `pkg_credito.desembolsar`, auditoría y estado final.
- [x] Si el paso 2 termina en timeout o error desconocido: **no revertir**. Dejar `DESEMBOLSANDO`. *(Hecho: 504 `DESEMBOLSO_PENDIENTE`, auditoría `DESEMBOLSO_SIN_CONFIRMAR` y log. Alerta: el panel de Operaciones, Cartera y Admin lista lo que la conciliación no resolvió en `credito.alertas.minutos-sin-confirmar` (15 min); sin tabla nueva, porque `tb_alerta_cartera` exige `id_credito`.)*
- [x] Crear la conciliación (job programado y botón de operaciones) que consulte al core por la clave y complete o anule el desembolso. *(Job `Conciliacion` cada `credito.conciliacion.cada-ms`. El botón es «Reintentar desembolso» en el expediente.)*
- [x] Agregar a `BE/integracion/Clientes.groovy` la consulta de una operación por clave.

**Simulador** (`BE/simulador/SimuladorController.groovy`)
- [x] Si llega la misma clave dos veces, devolver el mismo comprobante sin acreditar de nuevo.
- [x] Agregar el endpoint de consulta por clave.

**Criterios de aceptación**
- Con un timeout simulado después de acreditar, reintentar no acredita dos veces.
- Toda solicitud que quede en `DESEMBOLSANDO` aparece en la conciliación.

> Matiz de la validación: dos desembolsos simultáneos **no** crean dos créditos, porque el paquete hace `FOR UPDATE` y el segundo falla con ORA-20021 antes de acreditar. El riesgo real son los reintentos y el timeout.

### 🔴 T02 · Pago desde la app idempotente y con reverso confiable (absorbe M5)
**Rama:** `fix/pago-idempotente` · **PR:** `fix(core-api): pagos idempotentes con clave del cliente`

Hoy el pago debita en el core y después registra en Oracle. Si el registro falla, intenta revertir con `REV-…`; si el reverso también falla, el socio pierde el dinero sin constancia. Tampoco hay clave de idempotencia, y la referencia sale de `currentTimeMillis().takeRight(9)`, que puede repetirse.

**Base de datos**
- [x] Crear la tabla `tb_pago_intento`: clave única, crédito, monto, estado (`PENDIENTE`, `DEBITADO`, `REGISTRADO`, `REVERSO_PENDIENTE`, `FALLIDO`) y fechas, con su migración.

**Backend** (`CarteraServicio.pagar` y `MovilController.pagar`)
- [x] Leer el header `Idempotency-Key`. Si la clave ya existe, devolver el resultado guardado sin volver a debitar.
- [x] Usar la clave como referencia ante el core y eliminar `currentTimeMillis`.
- [x] Si falla el reverso: estado `REVERSO_PENDIENTE` y reintento automático. *(Hecho. Alerta en el mismo panel de operaciones sin confirmar; prueba `PanelSinConfirmarTest`.)*
- [x] Incluir estos intentos en la conciliación de T01.

**Frontend móvil** (`src/UIs/movil/src/api.ts` y `paginas/Credito.tsx`)
- [x] Generar un UUID por intención de pago, reutilizarlo en los reintentos y deshabilitar el botón mientras el pago está en curso.

**Criterios de aceptación**
- Dos pagos con la misma clave producen un solo débito.
- Con el registro y el reverso fallando, el intento queda en `REVERSO_PENDIENTE` y es visible para operaciones.

### 🔴 C1 · El comité no puede aprobar condiciones fuera de la política del producto
**Rama:** `fix/condiciones-comite` · **PR:** `fix(core-api): validar condiciones de la resolución del comité`

Hoy `ajustarCondiciones` exige monto ≤ solicitado, monto ≥ mínimo y plazo ≤ máximo, pero `resolverComite` aplica el monto y el plazo del comité sin ninguna validación. Además, si `rci > 40 %`, `MotorScoring.condiciones` reemplaza el monto del comité por el cupo de capacidad, que puede ser **mayor** que lo aprobado.

**Backend**
- [x] Extraer de `ajustarCondiciones` un método `validarCondiciones(monto, plazo, solicitud, producto)` y llamarlo también en `resolverComite`.
- [x] En `resolverComite`, aplicar el monto y el plazo del comité a la entrada y **después** ejecutar `motor.evaluar(e)`.
- [x] En `MotorScoring.condiciones`, usar `monto = min(e.monto, max(montoMinimo, cupoPorCapacidad))`.

**Criterio de aceptación:** un comité con monto mayor que el solicitado o plazo mayor que el máximo recibe 422, y el monto final nunca supera el del comité.

### 🔴 C2 · No desembolsar sin garantías constituidas
**Rama:** `fix/desembolso-garantias` · **PR:** `fix(database): exigir garantías constituidas para desembolsar`

Hoy `formalizar` solo pasa a 5.2 con contrato, pagaré **y** garantías, pero `pkg_credito.desembolsar` no comprueba `garantias_constituidas`.

**Base de datos**
- [x] En `03_pkg_credito.sql` (línea 168), agregar `OR v_cond.garantias_constituidas <> 'S'` y actualizar el mensaje del error.
- [x] Crear la migración con el nuevo `PACKAGE BODY`.

**Criterio de aceptación:** un desembolso con garantías pendientes falla con ORA-20020.

### Pruebas del bloque 1 (parte de T04)
- [x] Crear `tests/Services/core-api/IntegrationTests/` y agregarlo al `sourceSets` de `build.gradle`. *(Tarea `integrationTest`, aparte de `test`; corre en el CI y con `make test-integracion`.)*
- [x] Usar Testcontainers (`oracle-free`) que ejecute `src/Database/oracle/*.sql`, y WireMock para el core y el buró con escenarios de timeout, 500 y respuestas lentas. *(`FallasDelCoreTest`: 8 escenarios de desembolso y pago con su conciliación. Encontró un fallo real: una conexión cortada o un timeout al leer el cuerpo llegaba como `RestClientException` genérico, salía como 500 y el desembolso no quedaba auditado como pendiente. Corregido en `ClienteHttp`.)*
- [~] Cubrir los criterios de aceptación de T03, T01, T02, C1 y C2. *(Cubiertos con pruebas unitarias con dobles en memoria: `PagoIdempotenteTest`, `DesembolsoTest` y `MotorScoringTest`. Las de integración con Oracle y WireMock quedan para T04, bloque 2.) Actualización bloque 2: el recorrido `tests/e2e` ya ejercita desembolso, pago idempotente y garantías contra Oracle real. **Sigue pendiente:** el arnés Testcontainers + WireMock para los escenarios de falla del core (timeout, 500, respuesta lenta), que el e2e no puede provocar.*

---

## Bloque 2 · Seguridad y cumplimiento (P1)

### 🟠 A2 + T07 · Configuración segura por defecto
**Rama:** `fix/configuracion-segura` · **PR:** `fix(core-api): sin secretos ni perfil simulador por defecto`

Hoy un jar sin variables arranca con el perfil `simulador`, es decir, con `/sim/**` y `/auth/demo` (que devuelve la clave de las cuentas demo), y con el secreto JWT público del repositorio. Cualquiera puede fabricar un token de `ADMIN`.

**Backend**
- [x] En `application.yml`, quitar `spring.profiles.default` y los valores por defecto de `CREDITO_JWT_SECRET` y `CREDITO_DB_PASSWORD`.
- [x] Crear `application-simulador.yml` con los valores de desarrollo.
- [x] Crear `application-produccion.yml` con `server.error.include-message: never`.
- [x] En `SeguridadConfig.claveJwt`, fallar al arrancar si el secreto es el de desarrollo y el perfil no es `simulador`.

**Entorno de desarrollo** (detectado en la validación)
- [x] Fijar `SPRING_PROFILES_ACTIVE=simulador` en la tarea `bootRun` de `.vscode/tasks.json`, en `.devcontainer/docker-compose.yaml` y en `.devcontainer/scripts/post-create.sh`.

**Criterio de aceptación:** `java -jar core-api.jar` sin variables de entorno no arranca.

### 🟠 A1 · La IP no se puede falsificar con `X-Forwarded-For`
**Rama:** `fix/ip-cliente` · **PR:** `fix: IP del cliente confiable en nginx y core-api`

Hoy nginx añade la IP real a lo que mande el cliente, y el backend toma el **primer** valor, que es el del cliente. Eso deja evadir el límite por IP de la recuperación de clave y permite falsificar las IPs de `tb_auditoria` y de la firma LOPDP.

**Infraestructura**
- [x] En `src/UIs/web/nginx.conf:17` y `src/UIs/movil/nginx.conf:17`, usar `proxy_set_header X-Forwarded-For $remote_addr;`.

**Backend**
- [x] En `BE/comun/UsuarioActual.groovy:37`, tomar el último salto, o configurar `server.forward-headers-strategy: native` con proxies de confianza.

### 🟠 T05 + M4 · Autorización por rol en cada endpoint
**Rama:** `fix/autorizacion-por-rol` · **PR:** `fix(core-api): autorización por rol en cada endpoint`

Hoy la regla `/api/v1/** → hasAnyRole(todos)` (`SeguridadConfig.groovy:84`) deja entrar a cualquier rol del personal, y solo 13 endpoints tienen `@PreAuthorize`. `anyRequest().denyAll()` ya existe (línea 85). Por su parte, `MovilController.pagar` responde 403 ante un crédito ajeno, lo que permite enumerar créditos; la documentación promete 404.

**Backend**
- [x] Reemplazar la regla de la línea 84 por reglas por ruta y método, o poner `@PreAuthorize` en todos los endpoints del personal.
- [x] Filtrar campos sensibles según el rol (por ejemplo, cobranza no ve el detalle del buró).
- [x] Auditar las **lecturas** del expediente (las descargas de documentos ya se auditan).
- [x] **M4:** en `MovilController.pagar`, verificar la propiedad antes de pagar y lanzar `noEncontrado('El crédito')`.

**Documentación**
- [x] Escribir la matriz rol × endpoint en `docs/ARQUITECTURA.md`.

**Criterio de aceptación:** una prueba recorre la matriz completa (403 donde corresponde) y otra verifica el 404 ante un crédito ajeno.

### 🟠 T06 · Límite de intentos en login y recuperación
**Rama:** `fix/limite-intentos-login` · **PR:** `fix(core-api): límite de intentos en login y recuperación`

Hoy el login no limita intentos y, cuando el usuario no existe, no calcula el hash, así que el tiempo de respuesta revela qué usuarios existen. La recuperación de clave **ya tiene** límites (3 por usuario y 10 por IP), pero el contador por IP vive en memoria, no se comparte entre instancias, crece sin límite y depende de A1.

**Backend**
- [x] Contar los fallos de login por usuario e IP (con `tb_auditoria` o Bucket4j) y bloquear con espera progresiva (5 fallos → 15 min).
- [x] Calcular un hash de relleno cuando el usuario no existe.
- [x] Mover el contador de `RecuperacionClaveServicio` a un almacén compartido y acotar su tamaño.
- [x] Avisar por correo cuando una cuenta se bloquee.

### 🟠 A3 · Mensaje de KYC según el resultado
**Rama:** `fix/mensaje-kyc-web` · **PR:** `fix(web): mostrar el resultado real de la validación de identidad`

Hoy la Web muestra «Identidad validada…» aunque el backend responda OBSERVADO o RECHAZADO (en este último caso, la solicitud además queda cerrada).

**Frontend Web**
- [x] En `src/UIs/web/src/app/paginas/expediente.ts:181-186`, mostrar un mensaje según `r.resultado`, con tipo `error` para OBSERVADO y RECHAZADO, como hace la app móvil.
- [x] Agregar su prueba de componente. *Hecho como prueba de la función pura `avisoKyc` en `formato.spec.ts`: cubre los tres resultados sin montar el componente.*

### 🟠 A4 · El pago sugerido incluye la mora
**Rama:** `fix/pago-sugerido-mora` · **PR:** `fix: el pago sugerido incluye la mora`

Hoy los frontends sugieren pagar `pendiente` (capital más interés), pero `registrar_pago` aplica el dinero primero a la mora. Un socio en mora paga lo que le indica la app y sigue en mora.

**Base de datos**
- [x] Declarar `mora_cuota` en la especificación de `PKG_CREDITO`.
- [x] Agregar `mora` y `pendiente_con_mora` a `v_tabla_amortizacion` (`04_vistas.sql:184`), con su migración.

**Frontend Web**
- [x] En `paginas/credito.ts:404`, sugerir `pendienteConMora`.

**Frontend móvil**
- [x] En `paginas/Credito.tsx:50-58`, sugerir `pendienteConMora`.
- [x] No mostrar «Gracias por pagar a tiempo» si el crédito sigue en mora.

### 🟠 A5 · Balance completo en el canal móvil
**Rama:** `fix/balance-canal-movil` · **PR:** `fix: datos patrimoniales del canal móvil para el motor`

Hoy la app solo envía `ahorros`, así que pasivos queda en 0 y activos solo tiene los ahorros. El factor de endeudamiento del score depende casi por completo de si el socio llenó ese campo, y el mismo socio puntúa distinto en la Web.

**Frontend móvil**
- [x] En `paginas/Solicitar.tsx`, agregar los campos de deudas totales y bienes (inmuebles y vehículos).

**Backend**
- [x] En `MovilController.crear`, mapear esos campos y eliminar el mapeo muerto `f.deudas` (B6). Alternativa: imputarlos en `armarEntrada` y contarlos como imputados. *El controlador ya los mapeaba; faltaban en la app. `f.deudas` ahora es el saldo total (la cuota mensual sigue en `egresos.deudas`); se quitó `otrosActivos`, que nadie enviaba. Prueba: `MovilSocioTest`.*

### 🟠 T04 · Pruebas de integración y CI (resto)
**Rama:** `test/flujos-de-dinero` · **PR:** `test(core-api): pruebas de integración de flujos y estados`

**Pruebas**
- [x] Recorrido completo del CU-01 al CU-06.
- [x] Aislamiento entre socios (`MovilController.propia`).
- [x] Casos límite en `MotorScoringTest`: ingreso 0, tasa 0, plazo 1 y edad 75. *Encontraron dos fallos reales, ya corregidos: con ingreso 0, `BigDecimal.valueOf(Infinity)` lanzaba excepción; con tasa 0, `valorPresente` dividía entre cero.*

**CI**
- [x] Hacer que `ci-cd.yml` de la raíz ejecute `dev/credito-app/scripts/run-tests.sh` en los PRs que toquen `dev/credito-app/`. Hoy ningún workflow de la raíz menciona el proyecto (también cubre B4). *Premisa incorrecta: `ci-cd.yml` ya detecta `dev/credito-app` con `devops/scripts/detect-projects.sh` y corre pruebas, CodeNarc, Prettier, lint y typecheck. Se alineó `run-tests.sh` con el CI (ahora corre `format:check` y las pruebas de la web) y se corrigió el README. El recorrido e2e (`tests/e2e`, `make test-e2e`) necesita Oracle levantado y no entra en el CI.*

### 🟠 T08 · Alinear el SAD y el README con el código y registrar ADRs
**Rama:** `docs/adrs-y-readme` · **PR:** `docs: ADRs y README alineados con la implementación`

**Documentación**
- [x] Crear `docs/adr/` con su plantilla y estos ADR (en `dev/credito-app/docs/adr/`, estado *Propuesta* hasta que el equipo los revise):
  - ADR-001: monolito en capas en lugar de microservicios.
  - ADR-002: PWA en lugar de React Native.
  - ADR-003: logit con coeficientes ilustrativos.
  - ADR-004: lógica transaccional en `PKG_CREDITO`.
  - ADR-005: sin Redis, ESB ni Kubernetes en esta versión.
  - ADR-006: integraciones síncronas.
- [x] Reescribir el «Stack Tecnológico» del README de la raíz (líneas 71-141): describir lo construido y mover XGBoost, RAG, las 7 capas, React Native, ESB, Terraform y Kubernetes a una «Hoja de ruta». Quitar `@pjl/shared-contracts` (marca).
- [x] Actualizar la vista de implementación del SAD con la estructura real `dev/credito-app/src/...`.

---

## Bloque 3 · Diseño y consistencia (P2)

### 🟡 M1 · Eventos en su subetapa real
**Rama:** `fix/subetapas-linea-tiempo` · **PR:** `fix(core-api): registrar cada evento del motor en su subetapa`

La evaluación registra los eventos de filtros, capacidad, score y categoría en las subetapas 3.1–3.4 de la línea de tiempo.

**Backend**
- [x] En `SolicitudServicio.procesar` (líneas 277-290), registrar Integración en 2.3, Filtros en 3.1, Capacidad en 3.2, Modelo en 3.3, Segmentación en 3.4 y Matriz en 4.1.

**Scripts**
- [x] Hacer el mismo ajuste en `scripts/generar_datos_prueba.py` y regenerar con `make datos`.

### 🟡 M2 · Mapeo de errores ORA coherente
**Rama:** `fix/mapeo-errores-oracle` · **PR:** `fix(core-api): códigos HTTP coherentes para errores de Oracle`

**Backend** (`BE/config/ManejoErrores.groovy:45-56`)
- [x] ORA-20011 y ORA-20021 → 409, igual que `ErrorNegocio.conflicto`.
- [x] ORA-1400, 2290, 2291 y 1 → 422 con un mensaje útil.
- [x] Dejar el 503 solo para fallas de conexión.
- [x] Corregir el comentario de `03_pkg_credito.sql:9`.

### 🟡 M3 · Un bien sin valor comercial no debe dar 503
**Rama:** `fix/validacion-bienes` · **PR:** `fix: validar el valor comercial de los bienes`

**Frontend Web**
- [x] En `paginas/nueva-solicitud.ts`, `validar(6)`: exigir `valorComercial` ≥ 0 en cada bien.

**Backend**
- [x] Validar el valor comercial de cada bien completo en `SolicitudServicio.crear`.

### 🟡 M6 · Bloquear un segundo KYC
**Rama:** `fix/kyc-unico` · **PR:** `fix(core-api): no repetir el KYC de una identidad aprobada`

**Backend**
- [x] En `SolicitudServicio.validarIdentidad` (línea 140), responder 409 si ya existe un KYC con `resultado = 'APROBADO'`.

### 🟡 M7 · Documentación de la biometría
**Rama:** `docs/biometria` · **PR:** `docs: aclarar que la biometría está simulada`

**Documentación**
- [x] En `README.md:128` y `docs/ARQUITECTURA.md:42`, quitar la «selfie» o marcarla como pendiente: la app no captura imagen y la biometría sale de `externos.biometria(cedula)`.

### 🟡 T09 · Sesiones con JWT corto, renovación y revocación
**Rama:** `feat/sesiones-revocables` · **PR:** `feat(core-api): sesiones con renovación y revocación`

Los accesos nuevos usan HS256 y vencen en 15 minutos. El token de renovación rota dentro de una sesión con vencimiento de ocho horas.

**Base de datos**
- [x] Crear la tabla de refresh tokens: hash, usuario, expiración y revocación.

**Backend**
- [x] Bajar el access token a 10–15 min y agregar refresh con rotación.
- [x] Revocarlo al cerrar sesión, al desactivar al usuario y al cambiar la clave.
- [ ] Opcional: pasar a RS256/ES256.

**Frontend Web y móvil**
- [x] Renovar el token automáticamente en el interceptor (`nucleo/api.ts`) y en `api.ts`.

### 🟡 T10 · Fuente única para los cálculos financieros
**Rama:** `refactor/fuente-unica-calculos` · **PR:** `refactor: fuente única para los cálculos financieros`

La validación encontró **4** implementaciones de la cuota, no 3, y **2** de la tabla de amortización.

| Lugar | Implementación |
|---|---|
| Groovy | `MotorScoring.cuotaFrancesa` y la tabla de `InformacionServicio.simular` (`Servicios.groovy:230-237`) |
| PL/SQL | `PKG_CREDITO.cuota_francesa` y `generar_tabla_amortizacion` |
| Python | `scripts/generar_datos_prueba.py:134` |
| TypeScript | `src/UIs/web/src/app/paginas/nueva-solicitud.ts:274` |

**Documentación**
- [x] El [ADR-007](adr/ADR-007-dueno-de-cada-calculo-financiero.md) fija el dueño de cada cálculo: cartera y amortización en `PKG_CREDITO`, y evaluación y scoring en Groovy.

**Base de datos y backend**
- [x] Crear una función de simulación en `PKG_CREDITO` y hacer que `InformacionServicio.simular` la use.

**Frontend Web**
- [x] Quitar el cálculo local de la cuota y usar `/info/simulacion`.

**Pruebas y scripts**
- [x] Verificar las implementaciones de Oracle, Groovy y Python con `tests/vectores/cuotas.json`.
- [x] Validar la cuota del generador contra los vectores antes de regenerar los datos.

### 🟡 T11 · Modelo de scoring versionado
**Rama:** `refactor/modelo-scoring-versionado` · **PR:** `refactor(core-api): modelo de scoring versionado`

Las evaluaciones nuevas referencian la versión exacta del modelo y el hash permite verificar sus parámetros.

**Base de datos**
- [x] Crear `tb_modelo_scoring` (versión, estado, vigencia, parámetros en JSON y su hash) y referenciarla desde `tb_evaluacion`.

**Backend**
- [x] Leer los coeficientes, cortes y ajustes desde la tabla.
- [x] Permitir el modo sombra para comparar versiones sin afectar el dictamen.

**Documentación**
- [x] Documentar el protocolo de calibración (KS, Gini y backtesting) y la revisión de posibles discriminaciones con datos institucionales. [Guía de calibración](CALIBRACION_SCORING.md)

### 🟡 T12 · DTOs tipados y contrato OpenAPI
**Rama:** `refactor/dtos-openapi` · **PR:** `refactor: DTOs tipados y contrato OpenAPI compartido`

**Backend**
- [x] Tipar los cuerpos JSON con DTOs `@CompileStatic` y `jakarta.validation`. Tipar también las respuestas de sesión y simulación.
- [x] Publicar el contrato con `springdoc-openapi` en `/v3/api-docs`, solo con el perfil `simulador`.

**Frontend Web y móvil**
- [x] Generar los tipos con `openapi-typescript` y usarlos en `nucleo/api.ts` y `api.ts`.

**CI**
- [x] Fallar si el contrato cambia sin regenerar los tipos.

### 🟡 T13 · Resiliencia en las integraciones
**Rama:** `feat/resiliencia-integraciones` · **PR:** `feat(core-api): resiliencia en integraciones externas`

**Backend**
- [x] Configurar un circuit breaker y un bulkhead de Resilience4j por sistema. Reintentar una vez las lecturas con fallos transitorios. Los movimientos mantienen la conciliación de T01 y T02 mientras se verifica la idempotencia del core real.
- [x] Configurar los timeouts por sistema en `application.yml`.
- [x] Mantener la solicitud en su subetapa y devolver `503 PROCESAMIENTO_EN_ESPERA` si una integración impide completar la evaluación.

---

## Bloque 4 · Mejoras (P3)

### 🔵 T14 · Sacar los simuladores del jar de producción
**Rama:** `refactor/simuladores-externos` · **PR:** `refactor: simuladores como servicio de desarrollo`

**Infraestructura**
- [x] Mover los simuladores a WireMock (con los JSON actuales como *stubs*) en `docker-compose.services.yaml`.
- [x] Mover las cuentas demo (`/auth/demo`) al mismo perfil o servicio de desarrollo.

**CI**
- [x] Verificar que el jar del release no contiene `simulador/`.

### 🔵 T15 · Observabilidad
**Rama:** `feat/observabilidad` · **PR:** `feat(core-api): métricas, trazas y logs estructurados`

**Backend e infraestructura**
- [x] Agregar Micrometer con Prometheus: latencia por endpoint y por sistema, y conexiones del pool.
- [x] Agregar OpenTelemetry con un `X-Correlation-Id` de punta a punta.
- [x] Usar logs en JSON sin datos personales.
- [x] Crear alertas para `DESEMBOLSANDO` o `REVERSO_PENDIENTE` por más de N minutos, el pool agotado y el circuit breaker abierto.

### 🔵 T16 + B1 + B2 + B3 · Correcciones menores
**Rama:** `fix/validaciones-consultas` · **PR:** `fix(core-api): validaciones de límites, búsquedas y detalles del motor`

**Backend**
- [x] **T16** · En `BE/entidad/Repositorios.groovy`, `bandeja()`: usar `Math.max(1, Math.min(limite, 500))`. En Oracle, un límite negativo o 0 devuelve una lista vacía sin error.
- [x] **T16** · Escapar `%` y `_` en las búsquedas `LIKE` (con `ESCAPE '!'`) y validar los parámetros numéricos con `@Min`/`@Max`.
- [x] **B3** · En `MotorScoring.evaluar`, acotar `rci` a 99: la columna es `NUMBER(6,4)` y hoy se puede desbordar.
- [x] **B1** · Corregir el comentario de `MotorScoring.groovy:14`: duplicar los odds suma 50 puntos (factor 50/ln 2), no 72.
- [x] **B2** · Alinear `Cedula.valida` con la regla de la Web.

**Frontend Web**
- [x] **B2** · En `cedulaValida` (`nueva-solicitud.ts:92`), usar la misma regla de cédula/RUC que el backend.

### 🔵 T17 · Orden del repositorio
**Rama:** `chore/orden-repositorio` · **PR:** `chore: orden de documentación y guía para asistentes`

**Repositorio**
- [x] Revisar `docs/V1`–`V5` de la raíz: mantenerlos si la materia lo exige; si no, usar tags o releases para el histórico.
- [x] Crear `dev/credito-app/CLAUDE.md` con los comandos y las reglas de ramas y PRs.
- [x] Aclarar la relación entre `CONTRIBUTION.md` (proyecto) y `CONTRIBUTING.md` (raíz).

Se conservan V1–V5 porque el [índice académico](../../../docs/ULTIMAS_VERSIONES.md) referencia entregables de esas carpetas. La implementación local del bloque parte del bloque 3 en `feat/bloque-4-mejoras`. Los controles de PR y la revisión pertenecen al cierre en GitHub.

---

## Definición de terminado (todas las tareas)

- [ ] Rama desde `staging` con el prefijo correcto y PR con título Conventional Commit.
- [ ] Pruebas nuevas que cubran el cambio (obligatorio en los bloques 1 y 2).
- [ ] `make test` en verde, más `pr-policy` y `ci-ok`.
- [ ] Sin alertas nuevas de CodeQL, CodeNarc ni SpotBugs.
- [ ] Migración en `src/Database/migraciones/` si cambia el esquema o el paquete.
- [ ] `docs/ARQUITECTURA.md` o el ADR correspondiente actualizado si cambia el diseño.
- [ ] Una aprobación de otro integrante.

---

## Anexo A · Validación del documento de arquitectura

| ID | Resultado | Hallazgo |
|---|:---:|---|
| Encabezado | ⚠️ | `main @ 8534b53` no está en el clon local; las líneas citadas coinciden con `810588b`. |
| T01 | ✅ con matiz | Dos desembolsos simultáneos no crean dos créditos (el paquete hace `FOR UPDATE`); el riesgo real son los reintentos y el timeout. |
| T02 | ✅ | Confirmado tal como se describe. |
| T03 | ✅ incompleto | El `grep -A30` del documento no ve `externos.buro` ni `centralRiesgos` en `procesar`, y da como falso positivo `descargarDocumento`, que no es transaccional. Faltaban `validarIdentidad`, `registrarDocumento` y `CarteraServicio.pagar`. |
| T04 | ✅ | Además, ningún workflow de la raíz ejecuta las pruebas de credito-app. |
| T05 | ⚠️ | Son 13 `@PreAuthorize`, no 14. `anyRequest().denyAll()` ya existe; hay que cambiar la regla de `/api/v1/**`. Las descargas ya se auditan. |
| T06 | ⚠️ | `/auth/recuperar` ya tiene límites (3 por usuario y 10 por IP); los problemas son la IP falsificable y el contador en memoria. |
| T07 | ⚠️ ampliar | Quitar el perfil por defecto rompe `.vscode/tasks.json` y el devcontainer si no se fija el perfil allí. |
| T08 | ✅ | El README de la raíz confirma lo descrito (líneas 71-141). |
| T09 | ✅ | Confirmado. |
| T10 | ⚠️ ampliar | Son 4 implementaciones de la cuota (falta TypeScript) y 2 de la amortización. |
| T11 | ⚠️ | `tb_evaluacion.modelo` ya guarda una versión, pero sin ligarla a los parámetros. |
| T12 | ⚠️ | OpenAPI y `@pjl/shared-contracts` están en el README de la raíz, no en el de credito-app. |
| T13 | ✅ | Confirmado. |
| T14 | ✅ | Confirmado. |
| T15 | ✅ | Confirmado. |
| T16 | ⚠️ | Un límite negativo no da error en Oracle: devuelve una lista vacía. |
| T17 | ✅ | Confirmado. |

## Anexo B · Qué no se pudo verificar

- **Ejecución:** no se corrieron pruebas, builds ni Oracle. La conversión `CHAR(1)` → boolean de `Filas` sobre expresiones `CASE` no se comprobó en ejecución.
- **Contratos externos:** los del core, el buró, SB/SEPS, el Registro Civil y la nube privada solo se contrastaron con el simulador.
- **Revisión parcial:**
  - `05_datos_prueba.sql`: solo los IDs y el reinicio de las columnas IDENTITY.
  - Las plantillas `expediente.html` y `nueva-solicitud.html`: solo enumeraciones, roles y validaciones.
  - Los workflows de la raíz: solo se buscaron referencias a credito-app.

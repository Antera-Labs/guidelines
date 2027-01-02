# 08 · Informe de seguridad (SAD §12, pp. 82–84)

## 1. Controles implementados

| Control | Implementación | Verificación |
|---|---|---|
| JWT RS256 | `SeguridadConfig` + `ClavesRsa` (shared-core-security, ≥ 2048 bits); `DecodificadorJwt` | Prueba unitaria + E2E 401; token manipulado y `alg=none` → 401 (`riesgos_sad.py` A) |
| BCrypt | `DelegatingPasswordEncoder`; recifra PBKDF2 → BCrypt al iniciar sesión | Consulta de `tb_usuario` |
| Recuperación de la clave (personal) | Token de 256 bits, 30 min y un uso, guardado como SHA-256; respuesta igual exista o no la cuenta; 3 enlaces por cuenta (con la fila bloqueada) y 10 pedidos por IP cada 15 min entre réplicas | `RecuperacionClaveTest` (10) y `riesgos_sad.py` A con el enlace leído de Mailpit: [evidencia](evidencias/us-02-recuperacion-clave-2026-12-28.log) |
| RBAC | `@PreAuthorize` por endpoint; roles `JEFE_AGENCIA`, `CUMPLIMIENTO`; guardas de ruta en web-trx | E2E 403; matriz vertical de 10 casos (`riesgos_sad.py` A); guardas en navegador real (Playwright) |
| Autorización por recurso | `/movil/**` filtra por `idSocio` del token; lo ajeno responde **404** (no revela que existe) | IDOR horizontal: 5 casos 404, sin pago insertado ni desistimiento ajeno en Oracle (`riesgos_sad.py` B) |
| LOPDP | Consentimiento obligatorio (403) y FK en `tb_consulta_externa`; revocación desde la app | E2E |
| PLA/FT | 422, `BLOQUEADA`, derivación a Cumplimiento, también si el código dactilar falla; al socio solo se le dice que está en revisión | `ValidacionIdentidadTest` y E2E |
| Código dactilar (CU-1.2) | 5 intentos por solicitud, contados en `tb_auditoria`; otros 5 los autoriza el Jefe de Agencia con motivo; solo se guarda S/N, sin código ni hash | `ValidacionIdentidadTest` (12) y `riesgos_sad.py`: [evidencia](evidencias/us-02-kyc-2026-12-28.log) |
| Auditoría | `tb_auditoria` (login, KYC, motor, comité, formalización, desembolso, legalización, pagos, cobranza, consentimientos) | Aserciones en Oracle: cobranza 3+3, `MOTOR_EVALUACION` única bajo concurrencia, `FORMALIZACION` con tipo de operación |
| Secretos | Nada en Git; `k8s/secretos.ejemplo.env` sin valores; Secret `pjl-credito-secretos` | `archivos-sensibles.sh` |
| OWASP / cabeceras | CSP, `X-Frame-Options`, `nosniff`, `Referrer-Policy`, HSTS en Ingress; CORS cerrado | curl contra las imágenes |
| TLS 1.3 | `gateway-tls` (perfil `tls`) y `ssl-protocols TLSv1.3` en el Ingress | kind + ingress-nginx 1.15.1: TLS 1.3 aceptado, **TLS 1.2 rechazado**, 308 a HTTPS, HSTS y CSP (`verificar.sh` §2; certificado autofirmado de prueba) |
| Contenedores | Sin root (10001 / 101); K8s `runAsNonRoot`, `readOnlyRootFilesystem` donde aplica, PSA `restricted` | `docker inspect`, kubeconform, admisión PSA real en kind |
| Red (K8s) | NetworkPolicies de denegación por defecto | Aplicadas por el CNI en kind: un pod ajeno no alcanza oracle, scoring-ml, core-api ni web-trx; scoring-ml no alcanza Oracle ni Internet (`verificar.sh` §3) |
| Integraciones | `PoliticaIntegracion`: tiempos límite y reintentos solo en GET idempotentes; nunca en acreditaciones o débitos | `IntegracionResilienciaTest` (6) contra un servidor HTTP real |
| Simuladores | Solo perfil `simulador`; `GuardiaSimulador` impide producción | Arranque fallido verificado |

## 2. Preparado pero no operativo [Objetivo]

SSO / LDAP / LDAPS / SAML2 / OAuth2 / MFA: `DecodificadorJwt` acepta, **solo si se configura** `PJL_IDP_JWK_SET_URI`/`PJL_IDP_EMISOR`, tokens de un Identity Server para el personal (emisor exacto, JWKS por HTTPS, rol válido, sin SOCIO, MFA por `amr`); probado con un segundo par RSA en `DecodificadorJwtTest` (6), **no con un IdP real**. WAF, logs inmutables, Certificate Pinning y Keystore/Keychain (solo contratos en `shared/contracts/src/movil-nativa.ts`). **TDE verificado no activo** (`iac/oracle/tde-verificacion.sql` → `TDE_NO_ACTIVO`). Ninguno se declara implementado; detalle en [14](14-preparacion-arquitectura-objetivo.md).

## 3. Vulnerabilidades (Trivy 0.67.2, CRITICAL/HIGH con corrección, criterio del release)

| Imagen | Inicial | Tras el tratamiento | Tratamiento |
|---|---|---|---|
| core-api | 10 C / 26 H (Tomcat 10.1.48, Spring 6.2.12, Security 6.5.6, Jackson 2.19.2, Micrometer, glibc) | **2 C** | Spring Boot 3.5.16; `tomcat.version` 10.1.63; `jackson-bom.version` 2.21.10; `apt-get upgrade` en la imagen |
| web-trx | 3 C / 75 H (Alpine de nginx 1.27) | 0 | nginx-unprivileged 1.31-alpine + `apk upgrade` |
| app-socio | 3 C / 75 H | 0 | Igual |
| scoring-ml | 0 | 0 | — |

**Actualización (segunda iteración, 2026-12-14):** core-api migró a **Spring Boot 4.1.3** (Spring Framework 7.0.11, Security 7.1.3, Tomcat 11.0.27, Jackson 3.1.8, Groovy 5.0.8) según [ADR-0007](../adr/0007-spring-boot-4-por-seguridad.md). Trivy 0.67.2 con el mismo criterio y **sin exclusiones**: **0 CRITICAL / 0 HIGH en core-api, scoring-ml, web-trx y app-socio** ([evidencias/trivy-imagenes-2026-12-14.txt](evidencias/trivy-imagenes-2026-12-14.txt)). Las dos CVE de abajo quedan **resueltas**. Lo que se conserva abajo es el registro histórico. Nueva desviación: la versión del SAD es Spring Boot 3.5 / Groovy 4 (MR-06, bloqueado hasta su aprobación arquitectónica).

### Vulnerabilidades que estaban abiertas (resueltas en la segunda iteración)

| CVE | Paquete | Corrección | Alcance en core-api |
|---|---|---|---|
| CVE-2026-47884 (RCE vía `XsltView`) | spring-webmvc 6.2.19 | Solo en 7.0.9 | Requiere `XsltView` y un mapeo `/**` que renderice vistas; core-api solo tiene 10 `@RestController` JSON, sin vistas ni `ViewResolver` |
| CVE-2026-47890 (SSE con fragmentos de vista) | spring-webmvc 6.2.19 | Solo en 7.0.9 | core-api no usa SSE |

No hay versión 6.2.x OSS con la corrección. **No se creó ninguna exclusión de Trivy.** Se aplicó la opción (a): migración a Spring Boot 4 / Spring Framework 7.0.11 (ADR-0007). La ausencia de `XsltView` y SSE no se usó como resolución.

## 4. Análisis estático

CodeNarc: 0 violaciones P1. SpotBugs/FindSecBugs: 0 hallazgos. IP de auditoría (CWE-348): `UsuarioActual.ip()` usa `remoteAddr`; Tomcat acepta `X-Forwarded-For` solo de los proxies de confianza (`server.tomcat.remoteip.internal-proxies` = `PJL_PROXIES_CONFIABLES`: IP fijas del gateway y las SPA en Compose, CIDR de pods en Kubernetes), los nginx de borde sobrescriben el header con `$remote_addr` y el release no publica el 8080 de core-api. Verificado en `ProxiesConfiablesTest`; el despliegue institucional debe fijar su propia lista de proxies. CodeQL: en `sast.yml`, no ejecutado localmente.

## 5. Tercera iteración (2026-12-15)

| Control | Resultado | Evidencia |
|---|---|---|
| Imágenes | **5 imágenes** con 0 CRITICAL y 0 HIGH con corrección, sin exclusiones. La imagen Oracle del clúster de prueba tenía 29 HIGH con corrección (expat, krb5-libs, sqlite-libs). Se corrigieron aplicando los parches del sistema operativo al construirla (`database/Dockerfile`). La severidad de Trivy en `build.yml` queda fija: una variable del repositorio ya no puede rebajarla | [trivy-imagenes-2026-12-15](evidencias/trivy-imagenes-2026-12-15.txt) |
| WAF [Objetivo] | ModSecurity con CRS 4.31 delante del gateway, con reglas PJL. Repetido el 2026-12-22 con las reglas corregidas. **33/33**: inyección SQL, XSS, recorrido de rutas, LFI, RCE, escáneres, métodos y tamaño, peticiones legítimas y log sin claves ni tokens. E2E completo a través del WAF: **32/32**, sin falsos positivos | [waf-2026-12-22](evidencias/waf-2026-12-22.log) |
| TDE [Objetivo] | El procedimiento de activación se verificó **en una base desechable**: 13/13. La marca se lee en claro antes de activar y cifrada después; tras reiniciar abre con autologin; la reversión funciona. **TDE no está activo** en Compose, kind ni producción | [tde-activacion-2026-12-15](evidencias/tde-activacion-2026-12-15.log) |
| Logs inmutables | `tb_auditoria` de solo inserción: UPDATE y DELETE dan ORA-20790; TRUNCATE da ORA-20791, que Oracle informa dentro de ORA-04088. Vale también con SQL directo del usuario del esquema. Se verificó la migración sobre una base existente, con reversión y validación. El almacenamiento WORM y la separación de privilegios del DBA son institucionales | [auditoria-solo-insercion](evidencias/auditoria-solo-insercion-2026-12-15.log), `riesgos_sad.py` §K |
| IdP federado [Objetivo] | Probado contra un IdP local: JWKS por HTTPS, emisor exacto, rotación de claves, mapa de grupos a roles (grupos ambiguos rechazados, SOCIO excluido) y MFA por `amr`. `IdpFederadoTest` 6/6 | JUnit core-api |
| Integraciones | Contratos JSON Schema validados a la entrada y a la salida. `Idempotency-Key` en acreditaciones y débitos, que nunca se reintentan. Circuito por sistema. Auditoría con identificaciones enmascaradas. `X-Correlation-Id` validado: un valor malicioso se reemplaza y no entra en los logs | `IntegracionContratosTest` 6/6, [observabilidad](evidencias/observabilidad-2026-12-15.log) |
| App nativa [Objetivo] | El JWT se guarda solo en el llavero de hardware (Keychain/Keystore), con biometría o PIN. Certificate Pinning SPKI con al menos 2 huellas y TLS 1.3: se acepta la clave fijada, se rechaza una clave ajena y TLS 1.2 no llega a negociar. Sin huellas reales, la app arranca bloqueada | [app-nativa](evidencias/app-nativa-2026-12-15.log) |
| `/actuator/prometheus` | Se publica solo para el raspado interno. El gateway y el WAF bloquean `/actuator` desde fuera | `ataques_waf.py`, `validar_api_manager.py` |

## 6. Quinta iteración (2026-12-15)

| Control | Resultado | Evidencia |
|---|---|---|
| Imágenes | 0 CRITICAL y 0 HIGH con corrección en las 5, sin exclusiones | [trivy](evidencias/trivy-imagenes-2026-12-15-v22.txt) |
| API Manager | 61 rutas con los mismos permisos que core-api. El validador no leía `@PreAuthorize` en la clase y se corrigió | [ci-local](evidencias/ci-local-2026-12-15-v22.log) |
| Datos sensibles en los logs | Ninguno. El detector se prueba primero con casos que sí debe encontrar | [observabilidad](evidencias/observabilidad-2026-12-15-v22.log) |
| Cadena de suministro en la CI | npm sin scripts de instalación en el análisis de SonarQube; acción externa fijada por SHA | `.github/workflows/sonarqube.yml` |
| SonarQube en `main` | Sigue fallando sobre `d92b7d9`. Qué se corrigió y qué queda: [28 §4](28-auditoria-independiente-final.md) | Exige push |

## 7. Verificación final (2026-12-15)

| Control | Resultado | Evidencia |
|---|---|---|
| DAST, código final | 112 reglas superadas, 0 alertas altas o medias, 4 tipos de riesgo bajo y ningún 5xx en unas 6.300 peticiones | [dast](evidencias/dast-2026-12-15-final.log) |
| Imágenes | 0 CRITICAL y 0 HIGH con corrección, sin exclusiones | [trivy](evidencias/trivy-imagenes-2026-12-15-final.txt) |
| Secretos | gitleaks: 0 | [ci-local](evidencias/ci-local-2026-12-15-final.log) |
| Oracle por TLS (SAD, Tabla 9.2) | core-api se conecta por TCPS en 2484 sin cambiar código, y rechaza un certificado en el que no confía. **Preparado:** Compose y kind siguen usando 1521 sin TLS dentro de su red privada | [jdbc-tls](evidencias/jdbc-tls-2026-12-15-final.log) |
| Dependencias npm de producción | 0 vulnerabilidades. `app-socio` tiene 4 moderadas que solo intervienen al compilar (`vite-plugin-pwa`); corregirlas exige bajar de versión | `npm audit` |

### SonarQube local

Se analizó el árbol de trabajo con las reglas y el Quality Gate predeterminados, sin exclusiones nuevas ni avisos silenciados ([medidas](evidencias/sonar-local-2026-12-15-final.json)).

| Medida | Antes | Ahora |
|---|---|---|
| Avisos abiertos | 24 | **2** |
| Bugs · *code smells* · *hotspots* | — | 0 · 0 · 0 |
| Cobertura | 0 % | **92,5 %** (5.983 de 6.389 líneas) |
| Duplicación | — | 2,3 % |
| Quality Gate local | — | Superado |

- **Los 2 avisos son el mismo:** la subida de documentos admite 10 MB por archivo y 12 MB por petición, y la regla `java:S5693` sugiere 8 MB. El límite coincide con NGINX, el Ingress, el API Manager y la interfaz. Dejan la nota de seguridad en C. Hace falta que una persona decida si lo acepta o lo baja.
- **La cobertura no incluye core-api.** SonarQube no analiza Groovy; ese código lo comprueban JUnit, CodeNarc y SpotBugs, y no tiene porcentaje de cobertura medido. La edición Community tampoco analiza PL/SQL.
- **`main` en SonarQube Cloud sigue en rojo** hasta que haya un push. Esta medición es local y no lo sustituye.

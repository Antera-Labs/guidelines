# 12 · Informe de cumplimiento final (tercera auditoría, cierre de brechas)

> **Las cifras vigentes están en el [informe 33](33-informe-final-entrega.md)** (2026-12-15): 79,6 % estricto, 82 de 103. Este documento conserva la auditoría del 2026-12-14.

- **Fecha:** 2026-12-14 · **Referencia:** SAD v2.1.0 · **Rama:** `feat/sad-v2.1.0-spring-boot-4` (local, sin commit ni push)
- **Método:**
  - Cada fila de la [matriz](02-matriz-trazabilidad.csv) pasa a «verificado» solo con una prueba ejecutada y su evidencia en [evidencias/](evidencias/).
  - La métrica sale de `calcular_conformidad.py`. No se estima.
  - Se repitió la batería completa (abajo) y se desplegó el sistema en un clúster Kubernetes real local (kind).

## Porcentajes inicial y final

```text
Inicio de la directiva: estricto 59,4 % (60/101) · ponderado: prototipo 78,0 · objetivo 6,8 · documental 90,6
Final:
CUMPLIMIENTO VERIFICADO ESTRICTO: 76.7 % (79 verificados de 103 obligatorios aplicables)
  (avance ponderado secundario 1/0,5/0,25: 79.4 %; no es conformidad)

Por clasificación del SAD:
  Prototipo funcional (SAD «Implementado»)                                  85.5 %  (71/83; avance ponderado 88.0 %)  bloqueado 3, implementado no verificado 2, parcial 4, pendiente 3, verificado 71
  Preparación de la arquitectura objetivo verificada (SAD «Objetivo»)        0.0 %  (0/12; avance ponderado 6.2 %)  bloqueado 5, parcial 3, pendiente 4
  Conformidad arquitectónica y documental                                  100.0 %  (8/8; avance ponderado 100.0 %)  verificado 8

Por dominio:
  Funcional (casos de uso y API)                                            86.5 %  (32/37; avance ponderado 89.2 %)  bloqueado 1, parcial 4, verificado 32
  Seguridad                                                                 84.6 %  (11/13; avance ponderado 84.6 %)  pendiente 2, verificado 11
  Persistencia                                                              91.7 %  (11/12; avance ponderado 91.7 %)  bloqueado 1, verificado 11
  Integraciones                                                             12.5 %  (1/8; avance ponderado 15.6 %)  bloqueado 5, parcial 1, pendiente 1, verificado 1
  Kubernetes e infraestructura                                              75.0 %  (6/8; avance ponderado 78.1 %)  parcial 1, pendiente 1, verificado 6
  Calidad (ASR)                                                             25.0 %  (1/4; avance ponderado 25.0 %)  pendiente 3, verificado 1
  DevSecOps y CI/CD                                                         71.4 %  (5/7; avance ponderado 85.7 %)  implementado no verificado 2, verificado 5
  Arquitectónica (monorepo, BCE, tecnología)                                66.7 %  (4/6; avance ponderado 70.8 %)  bloqueado 1, parcial 1, verificado 4
  Arquitectónica y documental                                              100.0 %  (8/8; avance ponderado 100.0 %)  verificado 8

Opcionales (fuera del cálculo): 2 — DB-13, INF-08
No verificados: MR-05 (parcial), DB-10 (bloqueado), CU3-08 (bloqueado), CU5-01 (parcial), CU5-03 (parcial), CU6-04 (parcial), FE-04 (parcial), INT-01 (bloqueado), INT-02 (bloqueado), INT-03 (bloqueado), INT-04 (bloqueado), INT-05 (bloqueado), INT-06 (pendiente), INT-07 (parcial), SEC-10 (pendiente), SEC-11 (pendiente), INF-07 (parcial), DSO-01 (implementado no verificado), DSO-05 (implementado no verificado), ASR-02 (pendiente), ASR-03 (pendiente), ASR-04 (pendiente), MR-06 (bloqueado), INF-09 (pendiente)
```

**El cumplimiento verificado estricto es 76,7 %, no 100 %.** Los 24 requisitos no verificados se listan arriba con su estado. Ninguno se reclasificó para subir el porcentaje: MR-06 e INF-09 se añadieron y entran en el denominador.

## Requisitos verificados en esta iteración

SEC-13, SEC-04, SEC-06, SEC-09, API-11, CU2-01, CU2-03, CU5-02, CU6-01, CU6-02, FE-01, FE-02, FE-03, DOC-02 e INF-02…INF-06. Cada fila cita su prueba y su evidencia en la matriz.

## Vulnerabilidades

| Antes | Tratamiento | Después |
|---|---|---|
| CVE-2026-47884 y CVE-2026-47890 (CRITICAL; spring-webmvc 6.2.19) | No había corrección en 6.2.x. Se hizo la migración controlada a Spring Boot 4.1.3, Framework 7.0.11, Security 7.1.3, Tomcat 11 y Groovy 5.0.8. Se comprobaron JVM 21, Oracle, seguridad, el jar compartido, OpenAPI, Docker y los consumidores | **0 CRITICAL y 0 HIGH corregibles en las 4 imágenes, sin exclusiones** |

Esto **no es conformidad tecnológica completa**: el SAD exige Boot 3.5 y Groovy 4. La desviación queda registrada (ADR-0007, MR-06 bloqueado) y necesita aprobación arquitectónica.

## Kubernetes (kind v0.33, nodo v1.37, ingress-nginx 1.15.1, metrics-server 0.9.1)

| Verificación | Resultado |
|---|---|
| Topología | web-trx 2×80, app-socio 2×80, core-api HPA 2–4 en el puerto 8080, scoring-ml HPA 2–6 en el 8000, Oracle privado en el 1521. Sin Redis |
| TLS | Ingress acepta TLS 1.3 y rechaza TLS 1.2 |
| NetworkPolicies | Aplicadas de verdad: los accesos no permitidos se bloquean |
| HPA bajo carga | core-api llegó a 4 réplicas y scoring-ml a 6. En el nodo de 8 GB, 3 pods quedaron Pending por memoria |
| Autorrecuperación | core-api se reemplaza en 21 s; scoring-ml reinicia (0 → 1) |
| Rolling update y rollback | 78 peticiones sin ningún error. Con una imagen inválida el servicio sigue respondiendo y `rollout undo` lo restaura |
| Persistencia de Oracle | Tras reiniciar el pod: 87 → 87 filas, marcador conservado, sin reinicializar la base, y core-api se reconecta |
| E2E sobre K8s | flujo 32/32 · riesgos 40/40 · SD-06 con 2 réplicas: una ejecución diaria por tarea · Playwright 42/42 |
| Total `verificar.sh` | **44/45**. La falla era de datos de prueba en la segunda pasada; se corrigió la prueba y se repitió |

## Pruebas

| Prueba | Resultado |
|---|---|
| JUnit core-api | **39/39** |
| CodeNarc · SpotBugs | 0 P1 · 1 nota informativa |
| pytest scoring-ml | 9/9 |
| Builds de web-trx y app-socio | OK |
| Contratos OpenAPI | Sin cambios |
| E2E de flujo en Docker y K8s | 32/32 y 32/32 |
| E2E de riesgo en Docker y K8s | 42/42 y 40/40 |
| Playwright | 42/42 |
| Migración `tb_dictamen_scoring` | OK en Oracle, con respaldo, reversión e idempotencia |
| TDE | Verificado: no activo |
| IaC | Validado, no aplicado |
| Trivy | 0/0 |
| actionlint · shellcheck | OK · OK |

Rendimiento experimental en kind: p95 de inferencia 12,4 ms (ASR-01 < 300 ms cumplido en este entorno) y p95 de la API entre 92 y 144 ms. **ASR-02, ASR-03 y ASR-04 no se declaran cumplidos**: no se pueden medir sin operación real ([07 §13](07-informe-pruebas.md)).

## Estado real de componentes objetivo e integraciones

| Componente | Estado real |
|---|---|
| Core bancario, AVAL, Registro Civil, SB/SEPS y UAFE | **Simuladores** (dev/UAT) con guardia contra producción. Los adaptadores tienen tiempos y reintentos (solo GET) probados. **Ninguna integración real verificada** |
| Contabilidad | Sin adaptador ni contrato |
| ESB, MQ, API Manager y BPMN | No existen. URLs configurables y evento `DatosConsolidados` ([14](14-preparacion-arquitectura-objetivo.md)) |
| IdP, SSO y MFA | Decodificador preparado y probado. **Desactivado**: no hay IdP |
| LDAP, SAML2, WAF y logs inmutables | No existen |
| TDE | **No activo** (verificado en Oracle) |
| Kubernetes | **Desplegado y verificado en kind local**. No es producción |
| Terraform / Ansible | Validados, **no aplicados** |
| App nativa React Native | Solo contratos TypeScript. No se compiló nada para iOS ni Android |
| Redis | [Opcional], deshabilitado |

## Desviaciones, bloqueos y acciones externas

Están en [PROGRESS](PROGRESS.md) y [10](10-dependencias-y-bloqueos.md). En resumen:

- **Desviaciones:**
  - MR-06 (Boot 4 / Groovy 5);
  - MR-05 (7 workflows);
  - fusión de los tres motores en MotorScoring.
- **Bloqueos externos:**
  - parámetros institucionales (CU3-08, que afecta a CU5-01 y CU5-03);
  - integraciones INT-01…06;
  - `tb_dictamen_scoring` real (DB-10);
  - infraestructura [Objetivo];
  - ASR de operación.
- **Acciones externas:**
  - aprobar ADR-0007;
  - entregar los parámetros y los contratos de integración;
  - ejecutar el CI en GitHub (DSO-01, DSO-05), lo que requiere un push no autorizado en esta iteración;
  - medir los ASR en operación.

**Conclusión:** el prototipo implementa y verifica el **85,5 %** de los requisitos «Implementado» y todos los documentales. También se despliega y opera en Kubernetes real local. Aun así, el cumplimiento estricto del SAD v2.1.0 es **76,7 %** y **no es 100 %**. Lo que falta depende de decisiones y recursos externos: aprobación de la desviación de versiones, parámetros, integraciones, infraestructura [Objetivo] y operación real.

---

## Historial · segunda auditoría (conservada sin cambios)


- **Fecha:** 2026-12-14 · **Referencia:** SAD v2.1.0 · **Rama:** `feat/alineacion-sad-v2.1.0` (sin commit)
- **Método de la segunda auditoría:** se volvió a contrastar cada fila de la [matriz](02-matriz-trazabilidad.csv) con el repositorio (existencia de cada archivo, clase y método citados; búsqueda de comportamientos retirados: 428, `POST /cartera/monitoreo`, `POST /provisiones/calculo`, puerto 8090 → 0 coincidencias) y se repitió la batería completa: `./scripts/run-tests.sh todo` verde (core-api 24/24, scoring-ml 9/9, web-trx y app-socio compilan), E2E 32/32, Trivy, kubeconform 26/26, actionlint y shellcheck.

### Porcentajes (calculados, no estimados)

Salida de `python3 -I docs/compliance/calcular_conformidad.py`:

```text
Prototipo funcional: 78.0 % (82 requisitos; bloqueado 1, implementado no verificado 20, incumplido 1, parcial 4, pendiente 3, verificado 53)
Preparación de la arquitectura objetivo: 6.8 % (11 requisitos; bloqueado 5, parcial 3, pendiente 3)
Conformidad arquitectónica y documental: 90.6 % (8 requisitos; parcial 1, verificado 7)
Opcionales (fuera del cálculo): 2
```

Pesos: verificado 1,0 · implementado no verificado 0,5 · parcial 0,25 · pendiente / bloqueado / incumplido 0. La clasificación de cada requisito es la del SAD (Implementado / Objetivo / Opcional) más «Documental». Los ASR van dentro del prototipo aunque tres de ellos solo se pueden medir en producción: eso baja el porcentaje a propósito.

| Indicador | Valor | Lectura |
|---|---|---|
| **Prototipo funcional** | ver arriba | Flujos CU-01…CU-06, datos, motor y seguridad base verificados contra Oracle real. Restan: pruebas de UI, partes del E2E (cobranza, novación, recuperación), 2 CVE abiertos y ASR de operación |
| **Preparación de la arquitectura objetivo** | ver arriba | Bajo por diseño honesto: las integraciones reales están bloqueadas y ESB/IdP/WAF/TDE no existen; solo hay contratos, URLs configurables e IaC sin validar |
| **Conformidad arquitectónica y documental** | ver arriba | Vistas 4+1, OpenAPI, ADR y trazabilidad completos; la vista lógica corresponde por responsabilidad, no clase a clase |

### Estado real de componentes objetivo e integraciones

| Componente | Estado real |
|---|---|
| Core bancario, AVAL, Registro Civil, SB/SEPS, UAFE | **Simuladores** (dev/UAT) con guardia contra producción. Ninguna integración real verificada |
| Contabilidad | Sin adaptador |
| ESB, MQ, API Manager, BPMN | No existen; evento interno `DatosConsolidados` con contrato estable |
| Identity Server, SSO, LDAP/LDAPS, SAML2, MFA | No existen; core-api valida JWT con la clave pública |
| WAF, TDE, logs inmutables | No existen |
| Kubernetes | Manifiestos válidos (dry-run + kubeconform); **no desplegados** |
| Terraform / Ansible | Escritos, **sin validar** ni aplicar |
| App nativa React Native | Solo contratos TypeScript |
| Redis | [Opcional], deshabilitado; el sistema funciona sin él |

### Hallazgos que impiden declarar conformidad total

1. **SEC-13 incumplido:** CVE-2026-47884 y CVE-2026-47890 (spring-webmvc 6.2.19) siguen abiertos; corrección solo en Spring Framework 7. Requiere migrar a Spring Boot 4 o aceptación formal de riesgo.
2. Parámetros institucionales pendientes (antigüedad mínima, desgravamen, RAROC completo): bloqueo externo.
3. ASR de disponibilidad, tiempo de colocación y dictamen automático: sin medición posible en el prototipo.
4. Jobs nuevos del CI sin ejecución en GitHub.

**Conclusión:** el prototipo implementa y verifica el núcleo del SAD v2.1.0, pero **no** hay conformidad del 100 %, y este informe no la declara. Las brechas restantes son externas (integraciones, infraestructura, parámetros), una decisión de seguridad pendiente y pruebas por ampliar ([03](03-plan-implementacion.md), [10](10-dependencias-y-bloqueos.md)).

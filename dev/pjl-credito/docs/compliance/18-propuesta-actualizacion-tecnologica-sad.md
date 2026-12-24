# 18 · Propuesta formal de actualización tecnológica del SAD v2.1.0

- **Estado:** propuesta, **pendiente de aprobación arquitectónica**. Este documento no modifica el SAD oficial.
- **Fecha:** 2026-12-15
- **Actualización 2026-12-21:** la versión que se pide aprobar es ahora Spring Boot **4.1.4** (Framework 7.0.12, Security 7.1.4, Tomcat 11.0.30, Jackson 3.1.9). La 4.1.3 de la tabla trae Tomcat 11.0.27, afectado por CVE-2026-118028 (CRITICAL). Detalle en ADR-0007.
- **Requisito afectado:** MR-06 («Versiones tecnológicas del SAD: core-api Groovy 4 / Spring Boot 3.5»). Sigue **bloqueado** hasta la aprobación.
- **Decisión técnica de respaldo:** [ADR-0007](../adr/0007-spring-boot-4-por-seguridad.md)

## 1. Qué se pide aprobar

Cambiar en el SAD (Tabla 8.1b y §8) la línea tecnológica de `core-api` y de la biblioteca compartida `shared/core-security`:

| Componente | SAD v2.1.0 vigente | Propuesto (ya en la rama local) | Motivo |
|---|---|---|---|
| Spring Boot | 3.5 | **4.1.3** | La única corrección OSS de CVE-2026-47884 y CVE-2026-47890 está en Spring Framework 7.0.9 o superior |
| Spring Framework | 6.2 (por Boot 3.5) | 7.0.11 | Ídem |
| Spring Security | 6.5 (por Boot 3.5) | 7.1.3 | Lo fija el BOM de Boot 4.1.3 |
| Groovy | 4 | **5.0.8** | Boot 4 compila con Groovy 5. El código de negocio de core-api no cambió |
| Servidor embebido | Tomcat 10.1 | Tomcat 11.0.27 | BOM de Boot 4.1.3 |
| Jackson | 2.x | 3.1.8 | BOM de Boot 4.1.3. Las fechas salen en ISO-8601, igual que antes |
| Java | 21 | 21 (sin cambio) | — |

Nada más del SAD cambia: la arquitectura BCE, los contratos (`docs/openapi-v1.yaml`, 58 operaciones), el esquema Oracle (29 tablas `tb_*`, 12 `V_*`, 3 `LST_*`, `PKG_CREDITO`), los casos de uso, la seguridad y el despliegue siguen siendo los mismos.

## 2. Justificación

| Hecho | Evidencia |
|---|---|
| Con Boot 3.5.16 (la última 3.5.x), Trivy encuentra 2 CVE **críticos** con corrección en `spring-webmvc 6.2.19` | ADR-0007 §Contexto |
| La corrección 6.2.20 solo existe con soporte comercial. No hay versión OSS en la línea 6.2 | Aviso oficial de spring.io citado en ADR-0007 |
| El criterio del release es CRITICAL/HIGH con corrección = 0 y **sin exclusiones**: sin migrar, core-api no se puede publicar | `.github/workflows/build.yml` (severidad fija desde esta iteración), CLAUDE.md |
| Con Boot 4.1.3, las 5 imágenes quedan en 0 CRITICAL y 0 HIGH con corrección, sin `.trivyignore` | [trivy-imagenes-2026-12-15](evidencias/trivy-imagenes-2026-12-15.txt) |
| No hay regresión funcional | JUnit, E2E CU-01…06, E2E de riesgo A–K y navegador real: ver [07](07-informe-pruebas.md) y [16](16-validacion-ci-local.md) |

## 3. Alternativas evaluadas y descartadas

1. **Quedarse en Boot 3.5 con una exclusión de Trivy** («no usamos XSLT ni SSE»). Descartada: no corrige la dependencia y la directiva prohíbe las exclusiones.
2. **Comprar soporte comercial de Spring 6.2.20.** No disponible para el proyecto. Sería una decisión de la cooperativa (costo). Si se adopta, se puede volver a Boot 3.5 (ver §6).
3. **Sustituir Spring MVC por WebFlux 6.2.** También está afectado por CVE-2026-47890. Además cambiaría la arquitectura.

## 4. Riesgos de la propuesta y su tratamiento

| Riesgo | Tratamiento |
|---|---|
| Dependencias aún no certificadas para Boot 4 | Las versiones las fija el BOM, sin overrides. CodeNarc 3.7.0-groovy-4.0 analiza el código fuente sin incompatibilidades. SpotBugs avisa de cobertura algo menor en dos cierres anidados de Groovy 5 |
| Diferencias de comportamiento de Jackson 3 | Las fechas en ISO-8601 están verificadas en respuestas reales. El contrato OpenAPI no cambió (`ContratoOpenApiTest`) |
| El equipo de la cooperativa mantiene Boot 3.5 en otros sistemas | Solo afecta a core-api y a `shared/core-security`. La interfaz hacia los demás sistemas (REST, JWT RS256, Oracle) no cambia |

## 5. Qué cambia en el SAD si se aprueba

Este documento no cambia el SAD. Si la arquitectura aprueba la propuesta, la cooperativa haría estos cambios en su SAD:

- Tabla 8.1b y §8: «Groovy 5 / Spring Boot 4.1 (Spring Framework 7)» en lugar de «Groovy 4 / Spring Boot 3.5».
- El registro de cambios del SAD, que cita CVE-2026-47884 y CVE-2026-47890 como motivo.

Hasta entonces:

- MR-06 queda **bloqueado** en la matriz y en el cálculo estricto.
- No se declara conformidad tecnológica completa.

## 6. Reversión, si no se aprueba

El procedimiento está en ADR-0007 §Reversión.

- **Sin soporte comercial:** al revertir vuelven los 2 CVE críticos y el release vuelve a bloquear core-api. Revertir sin una corrección OSS de esos CVE contradice el criterio del release. Por eso la rama no revierte por su cuenta.
- **Con soporte comercial de Spring 6.2.20 contratado por la cooperativa:** se revierte a Boot 3.5 con 6.2.20 y MR-06 pasa a conforme sin cambiar el SAD.

## 7. Firmas requeridas

| Rol | Decisión | Fecha |
|---|---|---|
| Arquitectura de software de la cooperativa | Pendiente | — |
| Seguridad de la información | Pendiente | — |
| Responsable del producto | Pendiente | — |

# ADR 0007 · Migrar core-api a Spring Boot 4.1 para cerrar CVE críticos sin corrección en 3.5

- **Estado:** Aceptada técnicamente; **requiere aprobación arquitectónica** (desviación de versión del SAD)
- **Fecha:** 2026-12-14
- **Rama de trabajo:** `feat/sad-v2.1.0-spring-boot-4` (local)
- **Actualización 2026-12-15:** la propuesta formal para la arquitectura está en [18-propuesta-actualizacion-tecnologica-sad](../compliance/18-propuesta-actualizacion-tecnologica-sad.md). Trivy sigue en 0 CRITICAL / 0 HIGH con corrección en las 5 imágenes, sin exclusiones ([evidencia](../compliance/evidencias/trivy-imagenes-2026-12-15.txt)). La severidad del release queda fija en `build.yml`. MR-06 sigue **bloqueado** hasta la aprobación.
- **Actualización 2026-12-21:** core-api pasa a Spring Boot **4.1.4** (Spring Framework 7.0.12, Security 7.1.4, Tomcat 11.0.30, Jackson 3.1.9; Groovy sigue en 5.0.8) para corregir CVE-2026-118028 (Tomcat, CRITICAL). La imagen ya no incluye `pebble`, un binario de la imagen base que no se usa y tenía 5 CVE HIGH. Pruebas: 128 unitarias, [E2E 32/32](../compliance/evidencias/e2e-core-api-2026-12-21.log), [riesgo 108/108](../compliance/evidencias/riesgos-core-api-2026-12-21.log) y [Trivy en 0 CRITICAL / 0 HIGH](../compliance/evidencias/trivy-core-api-2026-12-21.txt). El resto del documento describe la migración original a 4.1.3.

## Contexto

Trivy (criterio del release: CRITICAL/HIGH con corrección) encontró en core-api, ya con Spring Boot 3.5.16 (la última 3.5.x), dos vulnerabilidades críticas en `spring-webmvc 6.2.19`:

| CVE | Aviso oficial (spring.io/security) | Versiones afectadas | Corrección |
|---|---|---|---|
| CVE-2026-47884 | SSRF/RCE con `XsltView` y un mapeo `/**` | 7.0.0–7.0.8, 6.2.0–6.2.19, 6.1.x, 6.0.x, 5.3.x | **7.0.9 OSS**; 6.2.20 solo soporte comercial |
| CVE-2026-47890 | Corrupción de flujos SSE con fragmentos de vista | 7.0.0–7.0.8, 6.2.0–6.2.19 | **7.0.9 OSS**; 6.2.20 solo soporte comercial |

Alternativas evaluadas:

1. **Corrección en la línea 6.2 / Boot 3.5:** no existe versión OSS; 6.2.20 requiere suscripción comercial (no disponible).
2. **Retirar `spring-webmvc`:** imposible sin abandonar Spring MVC; WebFlux 6.2 también está afectado por CVE-2026-47890.
3. **Exclusión de Trivy por no usar XSLT ni SSE:** descartada; no corrige la dependencia y no está autorizada.
4. **Spring Boot 4:** corrige ambas en OSS.

## Decisión

Spring Boot **4.1.3** (Spring Framework 7.0.11, Spring Security 7.1.3, Tomcat 11.0.27, Jackson 3.1.8, Groovy 5.0.8), la última versión de parche de la línea 4.1 (4.2.0 era una `.0`). Sin overrides de versiones: todo lo fija el BOM.

Cambios necesarios:

- `core-api/build.gradle`: plugin 4.1.3; `spring-boot-starter-web` → `spring-boot-starter-webmvc`; se retiran los overrides de Tomcat y Jackson.
- `shared/core-security`: `compileOnly` Groovy 5.0.8.
- `application.yml`: Jackson 3 ya no acepta `spring.jackson.serialization.write-dates-as-timestamps`; por defecto las fechas salen en ISO-8601 (verificado en la respuesta real).
- Código Groovy de core-api: sin cambios.

## Verificación

| Prueba | Resultado |
|---|---|
| Compilación, JUnit | 24/24 |
| CodeNarc / SpotBugs | 0 P1 / 1 nota `SERVLET_HEADER` (SpotBugs informa clases faltantes en dos cierres anidados de Groovy 5: cobertura algo menor) |
| Arranque contra Oracle 23 | OK (Spring Boot v4.1.3), sondas liveness/readiness 200 |
| E2E CU-01…CU-06 | **32/32** |
| Contrato OpenAPI | sin cambios |
| Trivy core-api | **0 CRITICAL / 0 HIGH** con corrección, sin `.trivyignore` |

### Verificación repetida con el código final (2026-12-15)

La tabla anterior es de la migración. Esta repite las comprobaciones sobre el código de la entrega:

| Pregunta | Resultado |
|---|---|
| ¿Compila sin APIs obsoletas? | Sí. Compilación limpia con `--warning-mode all`, sin avisos de obsolescencia |
| ¿Pasan las pruebas? | JUnit **84/84**, sin fallas ni omisiones |
| ¿Calidad estática? | CodeNarc 0 P1. SpotBugs: 2 notas `SERVLET_HEADER` |
| ¿Hay corrección gratuita en la línea del SAD? | **No.** En Maven Central la última 3.5 es 3.5.16 y la última 6.2 de Spring Framework es 6.2.19, la versión afectada |
| ¿Qué dice OSV de cada opción? | `spring-webmvc 6.2.19`: los dos CVE. Las seis piezas en uso (Spring Framework, Boot, Security, Tomcat, Jackson y Groovy): **0 avisos** |
| ¿Hay versiones más nuevas? | Spring Boot 4.2.0 es la primera de su línea. 4.1.3 y Groovy 5.0.8 son los últimos parches de las suyas |

Límites que conviene conocer antes de aprobar:

- SpotBugs no encuentra seis clases de cierres anidados que genera Groovy 5 (`SolicitudServicio`, `BacktestingNano` y `ContabilidadServicio`). Ese código lo cubren las pruebas, no el análisis estático.
- CodeNarc 3.7.0 usa el analizador de Groovy 4. Hoy no da errores, pero una sintaxis exclusiva de Groovy 5 podría no analizarse. Existe CodeNarc 4.0.0 y no se ha evaluado.
- La estabilidad se probó con pruebas funcionales, reinicios y carga breve en local, no con meses de operación.

**Esto justifica la decisión, pero no la aprueba.** MR-06 sigue bloqueado hasta que la apruebe la arquitectura.

## Consecuencias

- **Desviación del SAD:** la Tabla 8.1b y §8 fijan «Groovy 4 / Spring Boot 3.5». Pasar a Groovy 5 / Spring Boot 4.1 debe aprobarlo la arquitectura; hasta entonces la conformidad tecnológica de esa fila queda **pendiente de aprobación** (no se modifica el SAD).
- Se elimina el bloqueo del release por vulnerabilidades críticas.
- CodeNarc sigue con `3.7.0-groovy-4.0` (analiza el código fuente; sin incompatibilidades detectadas).

## Reversión

En la rama: restaurar en `core-api/build.gradle` el plugin `3.5.16`, `spring-boot-starter-web` y los overrides `tomcat.version=10.1.63` / `jackson-bom.version=2.21.10`; Groovy 4.0.32 en `shared/core-security`; y el bloque `spring.jackson.serialization`. Al revertir vuelven a aparecer los dos CVE y el release vuelve a bloquear core-api.

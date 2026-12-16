# 10 · Dependencias y bloqueos

> **Actualización 2026-12-15.** La lista vigente, con el detalle de preparación verificada y de lo que debe entregar la cooperativa, está en [17](17-requisitos-institucionales-pendientes.md). Cambios desde la iteración anterior:
> - **A-01 a A-03:** los parámetros ya no son columnas NULL. Son versiones en `PAR_VALOR`, con doble control y auditoría. En producción, sin valor `OFICIAL` la decisión se bloquea. Los valores siguen sin entregarse (CU3-08 bloqueado).
> - **CU5-01:** el débito de desgravamen y la legalización están verificados de extremo a extremo, con una tasa `SINTETICO_UAT`. Pasa a verificado; la tasa oficial sigue en CU3-08.
> - **SEC-11:** el procedimiento TDE se verificó en una base desechable. TDE **no** está activo en ninguna base del proyecto.
> - **MR-06:** hay una propuesta formal en [18](18-propuesta-actualizacion-tecnologica-sad.md).
> - **CU6-04 y MR-05:** verificados. El reporte diario se genera y se publica; los rulesets están activos en GitHub.
> - **Libros Excel:** se usaron para validar las fórmulas ([22](22-trazabilidad-fuentes-financieras.md)). No traen ninguno de los valores A-01 a A-03.
> - **Modelo ML:** el candidato entrenado con la cartera real no pasó la calibración ([24](24-entrenamiento-validacion-ml.md)). En producción decide el GLM v15.

> **Revisión final 2026-12-15** ([29](29-resolucion-requisitos-pendientes.md)): contabilidad ya tiene adaptador; el Monto Esperado tiene límites; la garantía solo cuenta con respaldo validado.

## A. Parámetros y decisiones institucionales (no se inventan)

| Id | Qué falta | Efecto actual | Quién |
|---|---|---|---|
| A-01 | Antigüedad mínima de socio para el Nanocrédito | `tb_producto_credito.antiguedad_minima_meses` NULL → el caso va a `SUJETO_VERIFICACION` | Riesgos / Gerencia |
| A-02 | Tasa del seguro de desgravamen | `tb_producto_credito.tasa_desgravamen` NULL → desgravamen 0 | Operaciones / aseguradora |
| A-03 | Componentes completos del RAROC (capital económico, costo de capital) | Se usa la TNA* del módulo v15 (fondeo, gasto operativo, PD×LGD, margen) | Riesgos |
| A-04 | Alcance de los pendientes de garantía real y del Monto Esperado (CU-05) | Se registran. El Monto Esperado debe estar entre 0 y lo aprobado, y no superar el neto; el desembolso lo acredita si existe | Crédito / Legal |
| A-05 | Módulo Nanocrédito v2 usaba PD 50/50 | Prevalece el SAD (60/40); históricas conservadas | Confirmación de Riesgos |
| A-06 | Rol que define las condiciones en CU-4.3: el SAD nombra a dos (`AsesorNegocios` y `AnalistaCredito`) | Lo hace el ANALISTA, como dicen DC-04, SD-04 y la Tabla 7.3 | Crédito |
| A-07 | Definición de «solicitud viable» para el 80 % de dictamen automático | Viable = supera los filtros de política ([30](30-analisis-dictamen-automatico.md)) | Riesgos |

## B. Datos

| Id | Bloqueo |
|---|---|
| B-04 | Estructura real de `tb_dictamen_scoring` en la base histórica de la cooperativa: no disponible. Se recuperó la del SAD v1 (§10: `id_dictamen` UUID, `id_solicitud` UUID, `score_num`, `veredicto`, `monto_sugerido`). La migración la conserva intacta como `BK_V210_DICTAMEN_SCORING` (sin borrar ni transformar: v1 no tiene las columnas obligatorias de `tb_evaluacion`). `2026-12-14_dictamen_scoring_inspeccion.sql` (solo lectura) mide filas, duplicados, nulos, huérfanas, claves UUID incompatibles y diferencias de score y veredicto frente a `tb_evaluacion`. Probado con una tabla v1 sintética y su variante UUID: migración idempotente, respaldo de 4 filas y validación OK (`evidencias/dictamen-scoring-2026-12-14.log`). **Falta** correr la inspección sobre la base real y decidir la conciliación. |

## C. Integraciones reales (solo simuladores en dev/UAT)

Core bancario, AVAL, Registro Civil, SB/SEPS, PLA/FT/UAFE y contabilidad: sin contratos, credenciales ni ambientes de prueba institucionales. Contabilidad tiene adaptador desde el 2026-12-15: el asiento sale por la bandeja, equilibrado y con las cuentas marcadas como pendientes. Falta el plan de cuentas.

## D. Infraestructura

Sin clúster Kubernetes, certificado ni almacenamiento RWX de la cooperativa. Los manifiestos se desplegaron y verificaron en un clúster **local** kind (ver [09](09-informe-infraestructura.md)); eso no es el clúster institucional. Terraform 1.13.5 y Ansible 2.19 validaron las plantillas (`evidencias/iac-validacion-2026-12-14.log`), sin aplicarlas: aprovisionar tiene costos y requiere credenciales. ESB/MQ/API Manager/Identity Server/SSO/LDAP/BPMN/WAF no disponibles; lo preparado está en [14](14-preparacion-arquitectura-objetivo.md). Oracle TDE verificado **no activo** (`evidencias/tde-verificacion-2026-12-14.log`).

## E. ASR no medibles en el prototipo

Disponibilidad 99,9 %, −40 % en tiempo de colocación y 80 % de dictamen automático requieren operación real y una línea base. La inferencia < 300 ms y los percentiles de latencia están medidos en laboratorio y en kind (`tests/rendimiento/medir_latencia.py`, [07](07-informe-pruebas.md)); no son mediciones de producción.

## F. Seguridad

CVE-2026-47884 y CVE-2026-47890 (spring-webmvc 6.2.19): **corregidas** con la migración a Spring Boot 4.1.3 / Spring Framework 7.0.11 (ADR-0007); Trivy 0 CRITICAL/HIGH en las cuatro imágenes, sin exclusiones. Queda un bloqueo nuevo, explícito: **la versión difiere de la del SAD** (Groovy 4 / Spring Boot 3.5) y necesita **aprobación arquitectónica** (MR-06). Hasta entonces no se declara conformidad tecnológica completa.

## G. Desviaciones registradas

- 7 workflows frente a los 6 que nombra el SAD: no se elimina ninguno porque todos son controles activos.
- La correspondencia DC ↔ código es por responsabilidad (BCE); el mapeo individual de las 45 clases está en [13](13-mapeo-clases-dc.md). Tres motores del SAD se realizan dentro de `MotorScoring` (KISS GLM v15).
- Spring Boot 4.1 / Groovy 5 en lugar de Spring Boot 3.5 / Groovy 4 (ADR-0007, por seguridad; pendiente de aprobación).

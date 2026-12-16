# 33 · Informe final consolidado

Fecha: 2026-12-15. Referencia vigente: SAD v2.1.0. Rama local `feat/sad-v2.1.0-spring-boot-4`, **sin commit ni push**. Sustituye al [26](26-informe-final-conformidad-tecnica.md).

## Conclusión

- El cumplimiento estricto es de **79,6 %** (82 de 103). **No es 100 %** y no subió con esta verificación.
- Todas las pruebas que se podían repetir en local pasan sobre el código final, incluidas Kubernetes y DAST.
- Faltan 21 requisitos: 19 dependen de la cooperativa y 2 de ejecutar los flujos en GitHub. Ninguno se puede cerrar en local.
- El sistema **no está listo para producción**: faltan parámetros oficiales, integraciones reales e infraestructura.
- El SAD v2.2.0 y el ADR-0007 siguen **sin aprobar**. El SAD original no se modificó.

## Indicadores

Se calculan con `calcular_conformidad.py`. Ninguno sustituye a otro.

| Indicador | Resultado |
|---|---|
| **Global estricto** | **79,6 %** (82/103) |
| Prototipo funcional | 89,2 % (74/83) |
| Seguridad | 84,6 % (11/13) |
| Arquitectónico y documental | 100 % (8/8) |
| Integraciones institucionales reales | 12,5 % (1/8) |
| Arquitectura objetivo en operación | 0 % (0/12) |
| Arquitectura objetivo preparada (no es conformidad) | 100 % (12/12) |
| Parte técnica local terminada y probada (no es conformidad) | 100 % (103/103) |
| Coherencia entre el SAD v2.2.0 y el código (no es conformidad) | 100 % (37/37) |

**Tres requisitos verificados admiten una lectura más dura:** CU3-01, CU6-04 y MR-05. Si se rechazaran las tres interpretaciones, el resultado sería 76,7 % (79/103). El motivo de cada una está en [32](32-auditoria-cruzada-codigo-SAD.md).

## Pruebas sobre la versión final

| Prueba | Resultado | Evidencia |
|---|---|---|
| Kubernetes (kind local y desechable) | **51/51** | [k8s-kind](evidencias/k8s-kind-2026-12-15-final.log) |
| Disponibilidad con un pod eliminado, 10 min | 0 de 2.392 peticiones fallidas | [k8s-kind](evidencias/k8s-kind-2026-12-15-final.log) |
| DAST (OWASP ZAP) | 0 alertas altas o medias, 4 tipos de riesgo bajo | [dast](evidencias/dast-2026-12-15-final.log) |
| E2E CU-01 a CU-06 | 32/32 en Docker, en kind y a través del WAF | [flujo](evidencias/e2e-flujo-docker-2026-12-15-final.log) |
| E2E de riesgo A–L | 72/72 en Docker y en kind, sin omisiones | [riesgos](evidencias/e2e-riesgos-docker-2026-12-15-final.log) |
| Navegador | 42/42 en Docker y en kind | [docker](evidencias/navegador-docker-2026-12-15-final.log), [kind](evidencias/navegador-kind-2026-12-15-final.log) |
| JUnit de core-api | 84/84 | [junit](evidencias/junit-core-api-2026-12-15-final.log) |
| web-trx · app-socio · app nativa | 49/49 · 29/29 · 12/12 | [ci-local](evidencias/ci-local-2026-12-15-final.log) |
| Python · scripts de la CI | 54/54 · 58/58 | [ci-local](evidencias/ci-local-2026-12-15-final.log) |
| Fórmulas contra los Excel | 6.432 de 6.432 cifras | [contraste](evidencias/contraste-excel-2026-12-15.json), [22 §6](22-trazabilidad-fuentes-financieras.md) |
| WAF · observabilidad | 21/21 · 25/25 | [waf](evidencias/waf-2026-12-15-final.log), [observabilidad](evidencias/observabilidad-2026-12-15-final.log) |
| Oracle: esquema · conexión por TLS | 3 validaciones · 4/4 | [esquema](evidencias/validacion-oracle-2026-12-15-final.log), [TLS](evidencias/jdbc-tls-2026-12-15-final.log) |
| Trivy, 5 imágenes | 0 críticas y 0 altas corregibles, sin exclusiones | [trivy](evidencias/trivy-imagenes-2026-12-15-final.txt) |
| CI local | 10/10 etapas | [16](16-validacion-ci-local.md) |
| SonarQube local | De 24 avisos a 2; cobertura de 0 % a 92,5 % | [sonar](evidencias/sonar-local-2026-12-15-final.json) |

Dos corridas no se cuentan como aprobadas y se repitieron: una interrumpida y una falla de observabilidad. La causa de cada una está en [07 §23](07-informe-pruebas.md). Lo que conserva evidencia anterior está en [07 §24](07-informe-pruebas.md).

## Qué cambió en esta revisión

- **Pruebas:** app-socio no tenía ninguna y ahora tiene 29; web-trx pasó de 3 a 49. La CI ya mide la cobertura.
- **SonarQube:** se corrigieron 22 avisos sin tocar las reglas.
- **DAST en la CI:** el SAD lo pide y ningún flujo lo ejecutaba. Está añadido; falta que corra en GitHub.
- **Oracle por TLS:** la Tabla 9.2 lo pide y la matriz no lo recogía. Ya hay una prueba.
- **Kubernetes:** se comprueban la recuperación de los cuatro servicios y la persistencia del expediente. El script se niega a correr fuera de un clúster kind.
- **SAD v2.2.0:** dos frases, sobre Oracle por TLS. Sin cambios en metas ni requisitos.

## Spring Boot 4.1 y Groovy 5

Compilan sin avisos de obsolescencia y pasan todas las pruebas. La línea 3.5 que pide el SAD sigue sin corrección gratuita para dos CVE, y las versiones en uso no tienen avisos en OSV. Los límites están en el [ADR-0007](../adr/0007-spring-boot-4-por-seguridad.md). **La decisión es de la arquitectura.**

## Dictamen automático

**33,3 % en la muestra sintética, frente a la meta de 80 %.** De 78 derivaciones al comité, 58 se deben a que falta la antigüedad mínima del Nanocrédito. No se movió ningún umbral. Aun con ese dato, sin Nanocrédito la muestra se queda cerca del 70 % ([30](30-analisis-dictamen-automatico.md)).

## Riesgos y limitaciones

1. **En producción no se aprobará ningún crédito** hasta tener los parámetros oficiales. Es un bloqueo deliberado.
2. **La meta del 80 % no está asegurada**, ni siquiera con esos parámetros.
3. **SonarQube Cloud y Trivy siguen en rojo en `main`** hasta que haya un push. El resultado local no los sustituye.
4. **core-api no tiene porcentaje de cobertura**, porque SonarQube no analiza Groovy. Tiene 84 pruebas unitarias y las E2E.
5. **Quedan 2 avisos de SonarQube** por el límite de subida de 10 MB por archivo. Alguien debe aceptarlo o bajarlo a 8 MB.
6. **El modelo candidato perjudica a los socios de otras provincias:** 26,8 % de falsos positivos frente a 5,0 % en Loja. No se usa; decide el GLM v15 ([24](24-entrenamiento-validacion-ml.md)).
7. **Las integraciones son simuladas** y el clúster tenía un solo nodo. Nada de esto acredita el 99,9 % ni el −40 % de tiempo de colocación.
8. **Que las fórmulas coincidan con los Excel no prueba que sus parámetros estén vigentes.** Los libros no llevan acta de aprobación.

## Pendientes externos

| Depende de | Requisitos | Qué falta |
|---|---|---|
| Cooperativa: entregas y plataformas (14) | CU3-08, DB-10, FE-04, INT-01 a INT-07, SEC-10, SEC-11, INF-07, INF-09 | Parámetros, accesos, certificados e infraestructura ([17](17-requisitos-institucionales-pendientes.md)) |
| Cooperativa: operación real (3) | ASR-02, ASR-03, ASR-04 | 30 días de operación, línea base y solicitudes reales |
| Cooperativa: decisión (2) | CU5-03, MR-06 | Confirmar las reglas de garantía y Monto Esperado; aprobar el ADR-0007 |
| GitHub (2) | DSO-01, DSO-05 | Push, para que corran CodeQL y el job `integracion` |

El análisis de cada uno está en [29](29-resolucion-requisitos-pendientes.md).

## SAD v2.2.0

[`SAD_Padre_Julian_Lorente_v2.2.0.docx`](../../../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx): 106 páginas, propuesta **pendiente de aprobación**. Sus 37 cambios están en [31](31-matriz-cambios-SAD-v2.2.0.csv) y la auditoría frente al original, en [32](32-auditoria-cruzada-codigo-SAD.md).

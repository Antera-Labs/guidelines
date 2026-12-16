# 32 · Auditoría cruzada: SAD v2.1.0, código y SAD v2.2.0

Fecha: 2026-12-15. Compara tres cosas: lo que pide el SAD oficial, lo que hace el código y lo que dice la propuesta v2.2.0. El detalle, cambio por cambio, está en la [matriz 31](31-matriz-cambios-SAD-v2.2.0.csv).

## Dos indicadores que no se suman

| Indicador | Resultado | Qué significa |
|---|---|---|
| **Conformidad con el SAD v2.1.0** | **82 de 103 (79,6 %)** | Lo único que cuenta como cumplimiento. El SAD v2.1.0 es el vigente |
| Coherencia de la propuesta v2.2.0 con el código | 42 de 42 cambios | El documento describe lo que existe. **No es cumplimiento**, y la v2.2.0 no está aprobada |

Aprobar la v2.2.0 cerraría un requisito, MR-06. Los otros 20 seguirían pendientes, porque la propuesta conserva las metas y la clasificación [Objetivo].

## Cómo se comprobó

| Control | Qué compara | Resultado |
|---|---|---|
| `generar_diagramas_sad.py --verificar` | 24 diagramas contra 62 clases, 33 tablas y 61 operaciones REST | Sin diferencias |
| `verificar_sad_word.py` | El Word contra el original: metas, secciones, tablas, figuras, referencias y numeración | Correcto |
| `verificar_sad_word.py` | El Word contra el código: rutas, tablas, clases, versiones, flujos, rulesets, réplicas y ADR | Correcto |
| `generar_contratos.py --verificar` | OpenAPI y tipos contra los controladores | 61 operaciones, sin cambios |
| `validar_api_manager.py` | Rutas y permisos del gateway contra core-api | 61 de 61 |
| `calcular_conformidad.py` | Que cada evidencia exista y que la matriz 31 cite el estado real de cada requisito | Correcto |

Los dos primeros controles de diagramas y contratos corren también en la CI. El del Word no, porque necesita el original, que no está en Git.

## Qué cambia en la arquitectura

De los 42 cambios, estos modifican la arquitectura o añaden una regla. El resto corrige el texto o documenta lo que ya existía.

| Cambio | Aprobación |
|---|---|
| Spring Boot 4.1 y Groovy 5 | Arquitectura (ADR-0007) |
| Regla de soporte de seguridad para publicar | Arquitectura |
| Bloqueo en producción sin parámetros oficiales | Arquitectura y Riesgos |
| Garantía con respaldo validado (dos columnas nuevas) | Riesgos y Crédito |
| Gobierno de los modelos de PD | Arquitectura y Riesgos |
| Socio sin historial en el buró: verificación manual (ADR 0008) | Riesgos |
| Reporte diario y sus consultas | Arquitectura |
| Bandeja de salida de eventos y asiento contable | Arquitectura y Contabilidad |
| Cuatro tablas de apoyo | Arquitectura |

## Diferencias que siguen abiertas

| Diferencia | Por qué sigue abierta |
|---|---|
| El SAD v2.1.0 pide Spring Boot 3.5 y el código usa 4.1 | Falta aprobar ADR-0007 |
| CU-4.3 tiene dos actores distintos en el SAD | Lo decide la cooperativa. La v2.2.0 lo anota sin resolverlo |
| El alcance de CU-05 (a) y (b) | Lo decide la cooperativa. La v2.2.0 describe el comportamiento provisional |
| Componentes [Objetivo] sin operar | Requieren infraestructura institucional. La v2.2.0 no los convierte en opcionales |

No queda ninguna diferencia técnica sin documentar entre el código y la propuesta.

## Los 103 requisitos, uno por uno

La matriz actual se comparó con su primera versión, del 2026-12-14, recuperada del historial de trabajo.

| Comprobación | Resultado |
|---|---|
| Filas de la primera versión | 103: 101 obligatorias y 2 opcionales |
| Filas actuales | 105: **103 obligatorias** y 2 opcionales (Redis: DB-13 e INF-08) |
| Eliminadas | **0** |
| Añadidas | 2, y ninguna está verificada: MR-06 e INF-09. Las dos bajan el porcentaje |
| Con otra clasificación, sección o texto del requisito | **0** |
| Con otro criterio de aceptación | 7 |

| Requisito | Cambio del criterio | Efecto |
|---|---|---|
| DB-06, DB-07 | Añaden la obligatoriedad de §10.3 | Más exigente |
| FE-01, FE-03 | Añaden el comportamiento en un navegador real | Más exigente |
| INF-05 | Añade el comportamiento en un clúster | Más exigente |
| DB-10 | De «filas trasladadas» a «conciliación con la base real» | No suma: sigue bloqueado |
| **CU6-04** | De «generado y distribuido» a «generado a diario y publicado al analista» | **Menos exigente que el primer criterio, pero igual al SAD.** CU-6.3 dice que core-api «publica el reporte de provisiones al analista» y no pide distribuirlo por otro canal. Aun así conviene que lo confirmes |

### Requisitos verificados que admiten otra lectura

Tres requisitos cuentan como verificados con una interpretación declarada. Con la lectura más dura de los tres, el estricto sería **79 de 103 (76,7 %)**.

| Requisito | Lectura usada | Lectura más dura |
|---|---|---|
| CU3-01 | El filtro de política rechaza y cierra la solicitud. Los indicadores se calculan, porque §10.3 los exige en `tb_evaluacion` | SD-03 dice que en ese caso «no se calcula capacidad de pago ni score» (cambio N-21) |
| CU6-04 | «Publicado al analista» | «Distribuido» por correo u otro canal |
| MR-05 | Existen los seis flujos del SAD y uno más | El SAD dice «6 flujos» y hay 7 |

## Lo que pide el SAD y no tiene fila propia

La matriz agrupa algunos enunciados. Al leer el SAD completo aparecieron estos sin fila propia. No se añaden al denominador para que el porcentaje siga siendo comparable; se declaran aquí.

| Enunciado del SAD | Situación |
|---|---|
| §3 Mantenibilidad: reentrenar el modelo sin alterar las API | Cubierto por CU3-04 y MR-03. El modelo se versiona aparte y el contrato no cambia |
| §3 Portabilidad: la misma ejecución en desarrollo, UAT y producción | Cubierto por INF-01 a INF-03 en local. Producción está sin probar |
| §9, Tabla 9.2: **JDBC sobre SSL/TLS (1521/2484)** | **Hallazgo nuevo.** La matriz no lo recogía. core-api se conecta por TCPS en 2484 cambiando solo la configuración, y rechaza un certificado ajeno: 4/4 ([jdbc-tls](evidencias/jdbc-tls-2026-12-15-final.log)). **Preparado, no operativo:** en Compose y kind sigue en 1521 sin TLS |
| §9, Tabla 9.2: mTLS y VPN hacia los servicios externos | Parte de INT-01 a INT-05, bloqueados |
| §2, capa 7: despliegue automático a producción | [Objetivo]. No hay entorno al que desplegar |
| §2 y §8.2: DAST | Ejecutado en local. Se añadió al job `integracion` de `ci-cd.yml`; en GitHub no ha corrido, porque exige push |

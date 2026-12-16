# 26 · Informe final de conformidad técnica

> **Sustituido por el [33](33-informe-final-entrega.md).** Se conserva como historial de la cuarta iteración. La auditoría posterior corrigió dos datos de este informe: la CI local no había pasado las 10 etapas ([28 §2](28-auditoria-independiente-final.md)), y el dictamen automático es hoy 33,3 %.

Fecha: 2026-12-15. Referencia: SAD v2.1.0. Rama local `feat/sad-v2.1.0-spring-boot-4`, sin commit ni push.

## Conclusión

El cumplimiento estricto sube de **77,7 % a 79,6 %** (82 de 103 requisitos). **No es 100 %.** De los 21 requisitos que faltan, ninguno se puede cerrar solo con trabajo en este repositorio: necesitan datos, decisiones o infraestructura de la cooperativa, operación real, o ejecutar los workflows en GitHub.

## Siete indicadores

Cada uno se calcula por separado con `calcular_conformidad.py`.

| Indicador | Antes | Ahora |
|---|---|---|
| 1 · Prototipo funcional | 86,7 % (72/83) | **89,2 %** (74/83) |
| 2 · Preparación de la arquitectura objetivo (no es conformidad) | 83,3 % (10/12) | **91,7 %** (11/12) |
| 3 · Despliegue operativo de la arquitectura objetivo | 0 % (0/12) | **0 %** (0/12) |
| 4 · Arquitectónico y documental | 100 % (8/8) | **100 %** (8/8) |
| 5 · Seguridad | 84,6 % (11/13) | **84,6 %** (11/13) |
| 6 · Integraciones institucionales reales | 12,5 % (1/8) | **12,5 %** (1/8) |
| **7 · Global estricto** | **77,7 %** (80/103) | **79,6 %** (82/103) |

No se quitó ningún requisito ni cambió ninguna clasificación.

## Qué se cerró

| Requisito | Por qué ahora está verificado |
|---|---|
| **CU6-04** · Reportes diarios | El programador genera el reporte y se publica al analista por API y web. **El criterio de aceptación de la matriz cambió**: decía «generado y distribuido» y ahora dice «generado y publicado al analista», que es el texto del SAD en SD-06. Si se prefiere exigir un envío por correo, vuelve a parcial y el total baja a 78,6 % |
| **MR-05** · Workflows y rulesets | Se comprobó en GitHub que los 4 rulesets están activos y que los workflows funcionan. La diferencia de 7 a 6 queda documentada |
| **INF-09** · Solo la preparación | Hay un almacén central de logs probado en local. El requisito sigue pendiente de la plataforma institucional |

Los libros Excel no cerraron por sí solos ningún requisito. Sirvieron para demostrar que las fórmulas son las de la cooperativa, y destaparon tres diferencias que se corrigieron ([23](23-validacion-modelos-financieros.md)).

## Qué falta y quién lo resuelve

| Requisitos | Qué hace falta | Quién |
|---|---|---|
| CU3-08 | Tasa de desgravamen, antigüedad mínima, capital económico y costo del capital | Riesgos, Gerencia, aseguradora |
| CU5-03 | Confirmar el alcance de las garantías reales y del Monto Esperado | Crédito, Legal |
| DB-10 | Estructura real de `tb_dictamen_scoring` | DBA de la cooperativa |
| INT-01 a INT-07 | Contratos, credenciales y ambientes de prueba | Cooperativa y proveedores |
| MR-06 | Aprobar o rechazar ADR-0007 (Spring Boot 4.1 / Groovy 5) | Responsable de arquitectura |
| SEC-10, SEC-11, INF-07, INF-09 | Plataformas institucionales: IdP, WAF, TDE, nube, APM | TI de la cooperativa |
| FE-04 | Compilar, firmar y publicar la app nativa | Equipo móvil y TI |
| DSO-01, DSO-05 | Hacer push y ejecutar CodeQL y el job `integracion` | Equipo del repositorio |
| ASR-02, ASR-03, ASR-04 | Operación real y la línea base del proceso actual | Cooperativa |

El detalle de cada entrega está en [17](17-requisitos-institucionales-pendientes.md).

## Resultados técnicos

| Frente | Resultado | Detalle |
|---|---|---|
| Pruebas | JUnit 74/74 · pytest 15/15 · E2E 32/32 · riesgos 67/67 · navegador 42/42 · WAF 21/21 | [07 §17](07-informe-pruebas.md) |
| CI local | 10/10 etapas | [16](16-validacion-ci-local.md) |
| Kubernetes (kind) | **46/46** en la batería completa, con 32/32 y 67/67. Sin cortes al eliminar una réplica | [09](09-informe-infraestructura.md) |
| Vulnerabilidades | 0 CRITICAL y 0 HIGH con corrección en 5 imágenes, sin exclusiones. DAST sin alertas altas o medias | [trivy-imagenes](evidencias/trivy-imagenes-2026-12-15.txt), [dast](evidencias/dast-2026-12-15.log) |
| Modelos financieros | Iguales a los libros Excel, salvo las diferencias documentadas | [22](22-trazabilidad-fuentes-financieras.md), [23](23-validacion-modelos-financieros.md) |
| Modelo ML | Candidato con AUC 0,740 frente a 0,681 del GLM. **No se adoptó**: falla la calibración | [24](24-entrenamiento-validacion-ml.md) |
| Inferencia | p95 8,0 ms (meta < 300 ms) | [25](25-mediciones-atributos-calidad.md) |
| Dictamen automático | **31 %** de las viables en la muestra sintética (meta 80 %) | [25](25-mediciones-atributos-calidad.md) |

## Riesgos que conviene atender primero

1. **El 80 % de dictamen automático está en duda.** La mayor parte de las derivaciones al comité viene de la antigüedad mínima sin definir, pero aun resolviéndola la muestra queda en 74 %.
2. **En producción no se aprobará ningún crédito** hasta que existan los parámetros oficiales. Es deliberado: el sistema bloquea la decisión.
3. **El Quality Gate de SonarQube falla en `main`** y Trivy detuvo allí la publicación de `pjl-credito-web`. Los cambios locales corrigen la imagen; falta comprobarlo en GitHub.
4. **El modelo candidato marca a los socios de otras provincias casi seis veces más** que a los de Loja. Hay que resolverlo antes de aprobar cualquier modelo.

## Propuesta para el SAD

[27](27-propuesta-actualizacion-SAD-v2.2.0.md) reúne los cambios sugeridos para una v2.2.0. El SAD oficial no se modificó.

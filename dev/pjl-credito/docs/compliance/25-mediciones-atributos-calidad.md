# 25 · Mediciones de los atributos de calidad (ASR)

Fecha: 2026-12-15. Mediciones locales, automáticas y repetibles, con datos sintéticos e integraciones simuladas. **Solo ASR-01 queda verificado.** Los otros tres necesitan operación real.

| ASR | Meta | Medido en local | Estado |
|---|---|---|---|
| ASR-01 · inferencia | < 300 ms | p95 **8,0 ms**, p99 9,8 ms | **Verificado** |
| ASR-02 · disponibilidad | 99,9 % | 0 s de corte al eliminar una de 2 réplicas en kind; 6,5 s con una sola réplica | Pendiente: exige 30 días de operación |
| ASR-03 · tiempo de colocación | −40 % | 0,95 s de tiempo del sistema por crédito | Pendiente: **no hay línea base** |
| ASR-04 · dictamen automático | 80 % de las viables | **33,3 %** en la rejilla sintética | Pendiente: no alcanza la meta en esta muestra ([30](30-analisis-dictamen-automatico.md)) |

Evidencia: [mediciones](evidencias/mediciones-2026-12-15.json).

## ASR-01 · Latencia

500 peticiones por endpoint, 16 clientes a la vez, Docker Compose.

| Operación | p50 | p95 | p99 | Errores | Peticiones/s |
|---|---|---|---|---|---|
| Inferencia del modelo (`inferenciaMs`) | 3,7 ms | **8,0 ms** | 9,8 ms | — | — |
| `POST /v1/pd`, con red | 25,7 ms | 32,0 ms | 34,6 ms | 0/500 | 609 |
| Bandeja de solicitudes | 36,7 ms | 55,5 ms | 98,8 ms | 0/500 | 402 |
| Cartera | 29,6 ms | 144,8 ms | 319,6 ms | 0/500 | 404 |
| Expediente | 25,9 ms | 40,8 ms | 50,9 ms | 0/500 | 576 |
| Inicio de sesión (BCrypt) | 106,5 ms | 135,9 ms | 147,3 ms | 0/166 | 142 |
| Dictamen completo, SD-02 → SD-03 | 398 ms | 425 ms | — | 8 solicitudes | — |

Los máximos de cada endpoint están en el archivo de evidencia.

## ASR-02 · Disponibilidad ante una caída provocada

Sonda cada 250 ms durante 10 minutos sobre una consulta de negocio. Cuenta como falla un error de red, un 5xx o más de 2 s. A los 3 min 20 s se elimina una instancia de core-api.

| Entorno | Réplicas | Tiempo caído | Disponibilidad en la ventana | MTTR |
|---|---|---|---|---|
| Docker Compose | 1 detrás del gateway | 6,5 s | 98,92 % | 6,5 s |
| Kubernetes (kind) | 2, detrás del Ingress | **0 s** (0 fallas en 2.397 sondas) | 100 % | No aplica |

Una ventana de 10 minutos con una falla provocada mide la recuperación, no la disponibilidad mensual. El 99,9 % mensual admite 43 minutos de corte.

## ASR-03 · Tiempo de colocación

Cinco créditos, de la solicitud al desembolso: mediana 0,95 s, máximo 1,24 s. Es solo tiempo de cómputo. En la práctica domina la espera de personas: documentos, firmas y comité.

**No se calcula ninguna reducción**, porque la cooperativa no ha entregado cuánto tarda el proceso actual. Con ese dato, el script da el porcentaje: `--linea-base-horas H --linea-base-fuente "…"`.

## ASR-04 · Dictamen automático

**Medición vigente: 39 de 117 viables, 33,3 %**, con 240 solicitudes y las reglas corregidas. Las causas y la sensibilidad están en [30](30-analisis-dictamen-automatico.md). Lo que sigue son las dos corridas anteriores, de 60 solicitudes, con el código previo a esas correcciones.

60 solicitudes por corrida, con montos, plazos e ingresos de una rejilla fija, repartidas entre consumo, microcrédito y Nanocrédito. Los umbrales financieros no se tocaron.

| | Corrida 1 | Corrida 2 |
|---|---|---|
| Evaluadas | 60 | 60 |
| Rechazadas por política (no viables) | 22 | 25 |
| **Viables** | **38** | **35** |
| Automáticas | 12 | 11 |
| Al comité | 26 | 24 |
| Errores | 0 | 0 |
| **Automáticas / viables** | **31,6 %** | **31,4 %** |

Por qué van al comité (corrida 2):

| Causa | Casos |
|---|---|
| Nanocrédito: falta definir la antigüedad mínima del socio | **15** |
| Microcrédito y consumo: 5 C's bajo el mínimo de 65 | 7 |
| Microcrédito: la PD excede el apetito y el pricing la compensa | 2 |

**La causa principal es un parámetro que debe entregar la cooperativa.** Sin contar el Nanocrédito, la proporción de la corrida 2 es 11 de 20 (55 %). Aun si los 15 casos de Nanocrédito se decidieran solos, serían 26 de 35 (74 %): por debajo del 80 %.

La cifra depende de la mezcla de la rejilla, que no representa la demanda real. Por eso difiere del 0,77 observado antes en otra muestra de UAT, y por eso ninguna de las dos acredita ni descarta el ASR.

## Repetir las mediciones

```bash
python3 -I tests/rendimiento/medir_latencia.py --api http://127.0.0.1:8080 --ml http://127.0.0.1:8000 --peticiones 500
python3 -I tests/rendimiento/medir_asr.py --api http://127.0.0.1:8080 --colocacion 5 --dictamenes 240
python3 -I tests/rendimiento/medir_asr.py --api http://127.0.0.1:8080 --disponibilidad 10 --incidente "docker restart -t 0 <core-api>"
```

En Windows usa `127.0.0.1`, no `localhost`: la resolución por IPv6 añade unos 2 s a cada petición del cliente y falsea el resultado.

En operación, las mismas métricas salen de Prometheus (`pjl:asr02…`, `pjl:asr04…`) y de `iac/observabilidad/asr.sql`.

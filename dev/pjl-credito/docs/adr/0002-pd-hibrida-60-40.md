# ADR 0002 · PD maestra híbrida 60/40 y ningún LLM en la decisión

- **Estado:** Aceptada
- **Fecha:** 2026-12-14

## Contexto

El SAD v2.1.0 fija PD_maestra = 0,60 × PD_interna + 0,40 × PD_buró. El módulo «Nanocrédito Digital v2» de la cooperativa usaba 50/50.

## Decisión

- Los dos motores (KISS GLM v15 y Nanocrédito, `nano-digital-v2-h6040`) usan 60/40 cuando existen ambas PD. La [ADR 0008](0008-socio-sin-historial-buro.md) detalla las excepciones por falta de historial y el relleno de persistencia.
- En KISS la PD interna procede de XGBoost de `scoring-ml`; si no responde en 3 s, el GLM v15 institucional. El Nanocrédito con historial usa la PD parametrizada según el nivel o el rechazo sin nivel. La PD del buró la entrega el buró o se deriva de su score con la tabla del módulo.
- Se persisten las tres PD (`NUMBER(6,5)`), el score 0–1000, la categoría A–E, la tasa RAROC, los factores y la versión del modelo.
- El RAG (TF-IDF) solo cita políticas para explicar. Ningún LLM interviene en el dictamen.
- No se inventan coeficientes: los parámetros que faltan quedan como bloqueos institucionales.

## Consecuencias

- Las evaluaciones históricas del Nanocrédito con 50/50 se conservan (modelo `nano-digital-v2`). La validación de la migración las excluye de la regla 60/40.
- El ASR de inferencia (< 300 ms) se mide aparte del tiempo de espera de la llamada (`inferenciaMs`).

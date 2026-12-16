# 05 · Trazabilidad de la vista de procesos (SD-00 a SD-06)

Cada diagrama de secuencia del SAD (§7, pp. 52–64) con los endpoints y la comprobación E2E que lo ejercita (`tests/e2e/flujo_sad.py`, resultado en [evidencias/e2e-2026-12-14.log](evidencias/e2e-2026-12-14.log)).

| SD | Flujo | Endpoints / mecanismo | Comprobaciones E2E |
|---|---|---|---|
| SD-00 | General: sesión, RBAC, avance de etapas | `/auth/login` (JWT RS256), `@PreAuthorize` | Sesiones por rol; 401 sin token; 403 por rol |
| SD-01 | Solicitud, KYC, documentos | `POST /solicitudes` (201/403), `…/kyc` (200/422), `…/documentos` (201) | LOPDP 403; 201; KYC 200; PLA/FT 422 + BLOQUEADA (personal y canal del socio); documentos 201×3 |
| SD-02 | Consolidación de datos | `…/datos-internos`, `…/datos-externos`; consultas en paralelo; evento `DatosConsolidados` tras el commit | 200; idempotencia (una sola decisión MATRIZ) |
| SD-03 | Evaluación y score (disparada por SD-02, sin endpoint) | `EvaluacionServicio` + scoring-ml | PD maestra = 0,60·interna + 0,40·buró; score, categoría, RAROC y factores persistidos |
| SD-04 | Decisión | matriz automática; `POST …/comite`; `PUT …/comite/fallo`; `PUT …/condiciones` | Condiciones antes del fallo → 409; fallo sin acta → 422; con acta → 200 y persistido |
| SD-05 | Formalización y desembolso | `POST /formalizaciones/validar`, `POST /formalizaciones`, `POST /desembolsos`, `PUT /desembolsos/{id}/legalizacion`, `PATCH /solicitudes/{id}` | Validación 200; pendientes de garantía; desembolso concurrente [201, 409]; legalización (403/200/422); desistida no se desembolsa (409) |
| SD-06 | Seguimiento y cobranza | `Programador` (02:00 / 02:30) con candado; sin endpoints de disparo | `POST /cartera/monitoreo` → 405, `POST /provisiones/calculo` → 404; candado probado con dos réplicas (ver 07 §5) |

Primera iteración: no cubrían cobranza, novación/refinanciamiento, MORA_CRITICA ni la recuperación tras una caída entre el commit y el evento.

**Segunda iteración** (`tests/e2e/riesgos_sad.py`, que comprueba en Oracle y no solo códigos HTTP; [evidencias/riesgos-2026-12-14.log](evidencias/riesgos-2026-12-14.log), [07](07-informe-pruebas.md)):

| SD | Comprobaciones añadidas |
|---|---|
| SD-00 | Matriz vertical de 10 casos; JWT manipulado y `alg=none` → 401; personal en la app del socio → 403 |
| SD-01 / SD-05 | IDOR horizontal (5 casos → 404) sin efectos en Oracle |
| SD-02 / SD-03 | 5 consolidaciones simultáneas → 1 evaluación, 1 decisión, 2 consultas, 1 auditoría; caída de core-api tras el commit con scoring-ml pausado → la recuperación produce exactamente una decisión; scoring-ml detenido → respaldo `glm-kiss-v15`, y al volver, XGBoost |
| SD-05 | Novación con su operación de origen: origen CANCELADO con saldo 0 y cuotas pagadas; nuevo crédito `NOVACION`; Monto Esperado = monto − desgravamen − saldo cancelado; refinanciamiento sin origen, origen ajeno y tipo inválido → 422 |
| SD-06 | Cobranza preventiva, temprana y judicial (DEMANDA → JUDICIAL), gestor ajeno 403, auditoría 3+3; programador con réplicas reales: cada tarea una sola vez al día, categorías = `PKG_CREDITO.CATEGORIA_POR_MORA`, MORA_CRITICA > 90 días, provisiones = créditos activos y Σ API = Σ Oracle |

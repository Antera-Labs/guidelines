# ADR-004 · Movimientos de dinero en `PKG_CREDITO` (PL/SQL)

- **Estado:** Propuesta (registra lo implementado)
- **Fecha:** 2026-12-07
- **Decisores:** DBA y desarrollo backend
- **SAD:** § 10 Vista de datos; CU-05 y CU-06

## Contexto

Desembolsar crea el crédito y su tabla de amortización. Pagar reparte el monto entre mora, interés y capital en varias cuotas. El cierre diario recalcula días de mora, categorías y provisiones sobre toda la cartera. Todo esto debe ser atómico y coherente aunque se llame desde la web, la app o un proceso nocturno, y la institución ya opera Oracle con un DBA.

## Decisión

Las operaciones que mueven saldos viven en el paquete `PKG_CREDITO`: `DESEMBOLSAR`, `GENERAR_TABLA_AMORTIZACION`, `REGISTRAR_PAGO`, `ACTUALIZAR_CARTERA`, `CALCULAR_PROVISIONES` y `AVANZAR_ETAPA`. core-api las invoca dentro de transacciones cortas (`Transaccion`), y las llamadas al core bancario quedan fuera de esas transacciones (ver ADR-006). Las lecturas se exponen con vistas `V_*`; por ejemplo, `V_TABLA_AMORTIZACION` ya trae la mora a la fecha.

## Alternativas consideradas

- **Toda la lógica en Groovy con JPA:** más fácil de probar con unidades, pero con más viajes a la base y bloqueos más largos. Además, deja el cierre diario a cargo de la aplicación.
- **Solo SQL en Groovy sin paquete:** dispersa la regla de prelación del pago (mora → interés → capital) en varios lugares.

## Consecuencias

- Atomicidad y bloqueo de filas en un solo lugar. El DBA puede auditar y optimizar la parte crítica.
- La lógica queda repartida entre dos lenguajes. La cuota francesa existe en Groovy (motor) y en PL/SQL (tabla), y la mora existía solo en PL/SQL hasta que la vista la expuso (A4). El bloque 3 del plan busca una sola fuente para cada cálculo.
- Las pruebas de PL/SQL hoy son de integración (`tests/e2e`). Falta un arnés propio (utPLSQL) para el paquete.
- Revisar si se cambia de motor de base de datos o si el equipo deja de tener DBA.

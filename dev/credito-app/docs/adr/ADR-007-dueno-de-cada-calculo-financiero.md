# ADR-007 · Un dueño para cada cálculo financiero

- **Estado:** Propuesta
- **Fecha:** 2026-12-07
- **Decisores:** DBA, desarrollo backend y frontend
- **SAD:** CU-03 (capacidad de pago), CU-05 (tabla de amortización), CU-06 (cartera y mora); complementa ADR-004

## Contexto

La cuota francesa estaba implementada cuatro veces y la tabla de amortización dos (bloque 3, T10):

| Dónde | Qué calculaba |
|---|---|
| `MotorScoring.cuotaFrancesa` (Groovy, `double`) | cuota para la capacidad de pago y las condiciones |
| `InformacionServicio.simular` (Groovy) | cuota y tabla del simulador público |
| `PKG_CREDITO.cuota_francesa` y `generar_tabla_amortizacion` (PL/SQL, `NUMBER`) | cuota y tabla del crédito real |
| `nueva-solicitud.ts` (TypeScript) | cuota estimada del formulario, sin redondeo y con división entre cero a tasa 0 |
| `generar_datos_prueba.py` (Python) | copia del motor para los datos de prueba |

Cuando el redondeo o la regla de la última cuota difieren, el socio ve en el simulador una cuota que no es la de su tabla.

## Decisión

| Cálculo | Dueño | Los demás |
|---|---|---|
| Tabla de amortización, mora, prelación del pago, cartera y provisiones | `PKG_CREDITO` (PL/SQL) | La consultan: el simulador usa `PKG_CREDITO.TABLA_SIMULADA`, la misma rutina que genera la tabla del crédito. |
| Evaluación: capacidad de pago, score, categoría y condiciones | `MotorScoring` (Groovy) | Su `cuotaFrancesa` es una estimación para evaluar. Debe coincidir al centavo con la de PL/SQL, y lo verifican los vectores compartidos. |
| Pantallas | Ninguno | Web y móvil piden la simulación a `/info/simulacion`; no calculan cuotas. |
| Datos de prueba | Generador Python | Verifica su cálculo de cuota contra los vectores en cada corrida. |

`tests/vectores/cuotas.json` lista casos de monto, tasa y plazo con su cuota esperada, incluidos tasa 0 y plazo 1. Lo leen la prueba de Groovy, la prueba de integración contra Oracle y el generador de datos.

## Alternativas consideradas

- **Todo en Groovy:** deja a PL/SQL generando una tabla que no controla, o exige mover `DESEMBOLSAR` y `REGISTRAR_PAGO` (ver ADR-004).
- **Una biblioteca compartida (JS/Java) para todos:** no llega a PL/SQL ni a Python, así que igual harían falta vectores.

## Consecuencias

- El simulador y la tabla del crédito aplican la misma regla de amortización. La simulación usa el tarifario publicado y el crédito usa la cuota pactada.
- La pantalla de la Web pide la cuota al servidor. Necesita conexión, pero el formulario ya la necesita.
- Los cambios en la fórmula de cuota requieren actualizar los vectores y verificar las implementaciones de Oracle, Groovy y Python.

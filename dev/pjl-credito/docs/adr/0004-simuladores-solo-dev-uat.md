# ADR 0004 · Integraciones por adaptador; simuladores solo en desarrollo y UAT

- **Estado:** Aceptada
- **Fecha:** 2026-12-14

## Contexto

El core bancario, AVAL, el Registro Civil, SB/SEPS, PLA/FT/UAFE y la contabilidad no están disponibles para el prototipo. El SAD prevé ESB, API Manager e Identity Server [Objetivo].

## Decisión

- core-api habla con cada sistema por un cliente HTTP (`integracion/`) configurable por URL: hoy el simulador de `/sim/**`, mañana el ESB o el sistema real.
- Los simuladores solo existen con el perfil `simulador`. `GuardiaSimulador` impide arrancar si el entorno o el perfil es de producción.
- Ninguna integración se declara real ni verificada: el E2E prueba el contrato contra simuladores.

## Consecuencias

- El paso a producción cambia URLs y credenciales, no código, mientras el ESB respete los contratos actuales.
- Los contratos reales de cada institución siguen pendientes (bloqueo externo).

# Registro de decisiones de arquitectura (ADR)

Formato: contexto, decisión y consecuencias. Fecha de todas: 2026-12-14, alineación con el SAD v2.1.0.

| ADR | Decisión | Estado |
|---|---|---|
| [0001](0001-oracle-unico-score-pjl.md) | Oracle 23 como única base transaccional (esquema SCORE_PJL) | Aceptada |
| [0002](0002-pd-hibrida-60-40.md) | PD maestra híbrida 60/40 y ningún LLM en la decisión | Aceptada |
| [0003](0003-evaluacion-asincrona.md) | Consolidación en paralelo y evaluación por evento después del commit | Aceptada |
| [0004](0004-simuladores-solo-dev-uat.md) | Integraciones por adaptador; simuladores solo en desarrollo y UAT | Aceptada |
| [0005](0005-redis-opcional.md) | Redis opcional y deshabilitado | Aceptada |
| [0006](0006-kubernetes-y-programador-distribuido.md) | Kubernetes en el namespace pjl-credito y programador con candado en Oracle | Aceptada |
| [0007](0007-spring-boot-4-por-seguridad.md) | Migrar core-api a Spring Boot 4.1 para cerrar CVE críticos | Aceptada técnicamente; requiere aprobación arquitectónica |
| [0008](0008-socio-sin-historial-buro.md) | El socio sin historial en el buró pasa a verificación manual (2026-12-16) | Aceptada técnicamente; pendiente de ratificación de Riesgos |

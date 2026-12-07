# Registro de decisiones de arquitectura (ADR)

Cada ADR cuenta una decisión que cambia la forma del sistema: qué se decidió, por qué y qué cuesta. Comparan la implementación de `dev/credito-app` con la arquitectura objetivo del SAD ([`docs/DAS.md`](../../../../docs/DAS.md)). Así nadie confunde lo construido con lo planificado.

| ADR | Decisión | Estado |
|---|---|---|
| [001](ADR-001-monolito-en-capas.md) | Un solo backend en capas (BCE), no microservicios | Propuesta |
| [002](ADR-002-pwa-en-lugar-de-react-native.md) | App del socio como PWA React, no React Native | Propuesta |
| [003](ADR-003-logit-con-coeficientes-ilustrativos.md) | Score con regresión logística de coeficientes ilustrativos | Propuesta |
| [004](ADR-004-logica-transaccional-en-pkg-credito.md) | Movimientos de dinero en `PKG_CREDITO` (PL/SQL) | Propuesta |
| [005](ADR-005-sin-redis-esb-ni-kubernetes.md) | Sin Redis, ESB ni Kubernetes en esta versión | Propuesta |
| [006](ADR-006-integraciones-sincronas.md) | Integraciones síncronas por REST, con idempotencia y conciliación | Propuesta |
| [007](ADR-007-dueno-de-cada-calculo-financiero.md) | Responsabilidad de los cálculos financieros | Propuesta |

**Estados:** *Propuesta* (escrita, sin revisar) → *Aceptada* (la aprueba el arquitecto del SAD) → *Reemplazada por ADR-NNN* u *Obsoleta*.

**Nueva decisión:** copia [`plantilla.md`](plantilla.md) como `ADR-NNN-titulo-corto.md`, llénala y agrégala a la tabla en el mismo PR que la implementa. Un ADR aceptado no se edita; si la decisión cambia, se escribe otro que lo reemplace.

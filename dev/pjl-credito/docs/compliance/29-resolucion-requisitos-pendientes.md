# 29 · Resolución de los 21 requisitos pendientes

Fecha: 2026-12-15. Cada requisito se volvió a analizar sin dar por hecho que dependía de terceros. En tres había trabajo técnico por hacer (INT-06, CU5-03 y ASR-04) y ya está terminado. **Ninguno cambia a «verificado»**, porque el criterio del SAD exige algo que no está en el repositorio.

| Id · sección | Criterio original | Qué hay | Trabajo técnico en esta revisión | Alternativa local y por qué no basta | Lo que falta |
|---|---|---|---|---|---|
| **CU3-08** · §4.4 | Valores aprobados de antigüedad mínima, desgravamen y RAROC | Registro versionado con doble control. Sin valor oficial, producción no aprueba | Se buscaron de nuevo en los tres libros: no están | Valores sintéticos en UAT. No son una política | Riesgos, Gerencia y aseguradora |
| **CU5-03** · SD-05 | Pendientes de garantía real y Monto Esperado | Los dos se registran y se usan en el desembolso | **Se limitó el Monto Esperado** | La regla es provisional: el propio SAD la deja «pendiente de confirmación» | Crédito y Legal |
| **DB-10** · §10 | Migrar `tb_dictamen_scoring` | Inspección, respaldo, migración y conciliación | Ninguno | Probado con estructuras sintéticas. La real puede diferir | DBA: estructura y extracto |
| **FE-04** · §6 | App React Native con Certificate Pinning y almacén seguro | Código, 12/12 pruebas y bloqueo sin huellas | Ninguno | La compilación nativa está excluida por la directiva | Cuentas de tienda, firma y huellas |
| **INT-01** · §2 | Core bancario real | Adaptador, contrato, idempotencia | Ninguno | Un simulador no es una integración | URL, credenciales y contrato |
| **INT-02** · §2 | Buró AVAL real | Adaptador con circuito y reintento solo de consultas | Ninguno | Igual que INT-01 | Convenio y ambiente de AVAL |
| **INT-03** · §2 | Registro Civil real | Adaptador | Ninguno | Igual que INT-01 | Convenio institucional |
| **INT-04** · §2 | SB/SEPS real | Adaptador, consulta en paralelo | Ninguno | Igual que INT-01 | Acceso institucional |
| **INT-05** · §2 | PLA/FT y UAFE real | Adaptador y bloqueo por coincidencia | Ninguno | Igual que INT-01 | Listas oficiales y acceso |
| **INT-06** · §2 | Asientos contables | Desembolso, pago y provisión salen como asiento equilibrado | **Adaptador nuevo.** La preparación pasa a verificada | El receptor es simulado y las cuentas figuran como pendientes | Plan de cuentas y formato |
| **INT-07** · §8.4 | ESB, MQ, API Manager, Identity Server, BPMN y WAF operativos | Cada pieza preparada y probada | Corregido el validador del API Manager | Kong y ModSecurity locales no son la plataforma institucional | Plataformas de la cooperativa |
| **SEC-10** · §12 | SSO, LDAP, SAML2 y MFA | OIDC con MFA probado con un IdP local | Ninguno | Levantar un LDAP está excluido por la directiva | IdP, grupos y cuentas |
| **SEC-11** · §12 | WAF, TDE y logs inmutables | WAF, procedimiento TDE y auditoría de solo inserción | Repetidas las pruebas de WAF y auditoría | TDE activo en una base desechable no protege la real | WAF, TDE y almacén con retención legal |
| **INF-07** · §9 | Terraform y Ansible aplicados | Código validado y convergencia en contenedor | Ninguno | Aplicarlo tiene costo y necesita autorización | Cuenta, red y credenciales |
| **INF-09** · §8.3 | APM, monitoreo y almacén de logs | Prometheus, Grafana, trazas y Loki | Corregida la búsqueda de datos sensibles | Solo opera en local | Plataforma institucional |
| **DSO-01** · §8.2 | CodeQL sin alertas altas | 0 resultados en `703ec18`, la base de esta rama | Ninguno | La licencia no permite la CLI fuera de GitHub. Semgrep y SpotBugs la complementan | Push |
| **DSO-05** · §8.2 | Validación de Oracle en la CI | Job escrito y sus pasos corridos en local | Corregida una falla que lo habría detenido | Una corrida local no es el runner | Push |
| **ASR-02** · §3 | 99,9 % de disponibilidad | Réplicas, alertas y medición de 10 minutos | Ninguno | Diez minutos no son un mes | 30 días de operación |
| **ASR-03** · §3 | −40 % en la colocación | Medición automática | Ninguno | Sin dato inicial no hay porcentaje | Línea base |
| **ASR-04** · §3 | 80 % de dictámenes automáticos | 33,3 % en la muestra sintética | **Causas corregidas y sensibilidad medida** ([30](30-analisis-dictamen-automatico.md)) | Una muestra sintética no es la demanda | Antigüedad mínima y solicitudes reales |
| **MR-06** · §2 | Spring Boot 3.5 y Groovy 4 | Spring Boot 4.1.3 y Groovy 5 por seguridad | SAD v2.2.0 §5 redactada | Volver a 3.5 reabre dos CVE | Aprobar ADR-0007 |

## Resumen

| Depende de | Requisitos | Cantidad |
|---|---|---|
| Entregas o plataformas de la cooperativa | CU3-08, DB-10, FE-04, INT-01 a INT-07, SEC-10, SEC-11, INF-07, INF-09 | 14 |
| Una decisión | CU5-03, MR-06 | 2 |
| Operación real | ASR-02, ASR-03, ASR-04 | 3 |
| Autorizar el push | DSO-01, DSO-05 | 2 |

Trabajo técnico pendiente en el repositorio: **0**. Cómo se activa cada entrega está en [17](17-requisitos-institucionales-pendientes.md).

## Segunda revisión, con las pruebas finales

Los 21 se volvieron a revisar buscando trabajo posible en local. **Ninguno cambia de estado.** Se encontraron dos mejoras que no cierran ningún requisito:

- **DAST en la CI**, dentro del job de DSO-05. Escrito y validado; falta que corra en GitHub.
- **JDBC sobre TLS**, que pide la Tabla 9.2 y no tiene requisito propio. Probado en una base desechable ([evidencia](evidencias/jdbc-tls-2026-12-15-final.log)); falta el certificado de la base institucional.

| De quién depende | Requisitos | Por qué no se puede cerrar aquí |
|---|---|---|
| **Cooperativa (19)** | CU3-08, CU5-03, DB-10, FE-04, INT-01 a INT-07, SEC-10, SEC-11, INF-07, INF-09, ASR-02, ASR-03, ASR-04 y MR-06 | Piden valores aprobados, accesos, infraestructura, operación real o una aprobación |
| **GitHub (2)** | DSO-01 y DSO-05 | Piden una ejecución en GitHub, es decir, un push |
| **Local (0)** | — | — |

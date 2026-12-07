# ADR-005 · Sin Redis, ESB ni Kubernetes en esta versión

- **Estado:** Propuesta (registra lo implementado)
- **Fecha:** 2026-12-07
- **Decisores:** arquitectura y DevOps
- **SAD:** § 8 capas 3, 4 y 5 (ESB, Message Queue, Kubernetes, Terraform, Redis opcional)

## Contexto

El SAD describe una plataforma completa: WAF, SSO con LDAP, API Manager, ESB, colas, Kubernetes, Terraform y una caché Redis opcional. La primera versión atiende a una cooperativa con decenas de usuarios internos y miles de socios. La institución no opera Redis ni un ESB.

## Decisión

El sistema se despliega con Docker Compose:

- **nginx** sirve cada SPA y hace de proxy a `/api`, con cabeceras de seguridad y `X-Forwarded-For` confiable.
- **core-api** es una sola imagen.
- **Oracle** persiste todo, incluidos los contadores de intentos de ingreso.

La autenticación es JWT propio de core-api. No hay caché, bus ni colas: las integraciones son REST directas (ADR-006). El Compose del release (`docker-compose.release.yaml`) exige los secretos por variable de entorno.

## Alternativas consideradas

- **Kubernetes:** escalado y autorreparación que este volumen no necesita, a cambio de operar un clúster.
- **Redis para sesiones o contadores:** el JWT no guarda estado, y los contadores en `tb_auditoria` ya los comparten todas las réplicas.
- **ESB / colas:** solo hay tres integraciones, todas REST. Un bus agrega un punto de falla sin traducir protocolos que hoy no existen.

## Consecuencias

- Se instala con un comando y hay pocas piezas que operar.
- Sin alta disponibilidad automática: una réplica más de core-api detrás de nginx es manual.
- SSO/LDAP, WAF y API Manager siguen en la hoja de ruta del README de la raíz. Si la institución los provee, core-api pasa a validar tokens del Identity Server (Spring Security lo soporta sin cambiar los `@PreAuthorize`).
- Revisar si hay más de una instancia por carga, o si aparecen integraciones asíncronas o con protocolos distintos de REST.

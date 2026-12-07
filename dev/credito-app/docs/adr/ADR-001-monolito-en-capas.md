# ADR-001 · Un solo backend en capas (BCE), no microservicios

- **Estado:** Propuesta (registra lo implementado)
- **Fecha:** 2026-12-07
- **Decisores:** arquitectura y desarrollo backend
- **SAD:** § 8 Vista de implementación (capa 2, "Services / Microservices"); § 6 Vista lógica (patrón BCE)

## Contexto

El SAD propone servicios separados: backend Groovy, motor de scoring en Python, orquestador BPMN y mensajería. El equipo es pequeño y el reto tiene plazo. Las seis etapas del flujo comparten las mismas tablas: solicitud, socio, crédito y cuotas. Además, casi todas las transiciones de estado deben ser atómicas con un movimiento de dinero.

## Decisión

`core-api` es un solo servicio Spring Boot en Groovy, organizado por paquetes según el patrón Borde-Control-Entidad del SAD:

- `frontera`: controladores REST del personal y del socio.
- `control`: servicios de negocio, el motor de scoring, la conciliación y la recuperación de clave.
- `entidad`: repositorios SQL, `Bd` y `Transaccion`.
- `integracion`: clientes REST del core, la nube privada y los servicios externos.
- `config` y `comun`: seguridad, manejo de errores y utilidades.

El orden de las etapas lo lleva `PKG_CREDITO.AVANZAR_ETAPA` y el historial de la solicitud, no un motor BPMN.

## Alternativas consideradas

- **Microservicios por etapa:** obligan a transacciones distribuidas (sagas) para pasos que hoy son una transacción Oracle, y a operar varios despliegues. Es más costo que beneficio para el volumen de una cooperativa.
- **Motor de scoring aparte en Python:** se descartó junto con XGBoost (ver ADR-003). El motor actual son unas 180 líneas sin dependencias.
- **Orquestador BPMN:** las etapas son lineales, con una sola bifurcación (comité); una tabla de etapas y un procedimiento bastan.

## Consecuencias

- Un solo artefacto (`.jar` en imagen Docker), un solo lugar donde aplicar seguridad, y las pruebas de controlador cubren la matriz de roles completa.
- Escala vertical o con réplicas idénticas detrás de nginx: el JWT no guarda estado y los límites de intentos viven en Oracle (`tb_auditoria`), así que no dependen de la memoria de una instancia.
- `Servicios.groovy` y `SolicitudServicio.groovy` son grandes. Si crecen, conviene partirlos por etapa dentro del mismo servicio antes de pensar en separar despliegues.
- Revisar si una etapa necesita escalar o desplegarse aparte (por ejemplo, un modelo de ML real que exija Python).

# ADR 0005 · Redis opcional y deshabilitado

- **Estado:** Aceptada
- **Fecha:** 2026-12-14

## Contexto

El SAD marca el Cache Server Redis como [Opcional].

## Decisión

- Redis solo existe en el perfil `cache` de Compose y `PJL_CACHE_REDIS_HABILITADO=false` en todos los entornos. core-api no depende de él: la caché de la nube privada es local (en memoria).
- No hay Redis en Kubernetes.

## Consecuencias

- Con varias réplicas, cada una tiene su caché informativa. Es aceptable porque solo guarda contenido de lectura (productos, tarifario, agencias).

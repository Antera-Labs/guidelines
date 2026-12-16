# ADR 0006 · Kubernetes en el namespace pjl-credito y programador con candado en Oracle

- **Estado:** Aceptada
- **Fecha:** 2026-12-14

## Contexto

El SAD (§9) define un namespace `pjl-credito` con core-api en HPA 2–4, scoring-ml en HPA 2–6 y un Ingress con TLS 1.3. Con varias réplicas, las tareas diarias (6.1 monitoreo y 6.3 provisiones) no deben ejecutarse más de una vez.

## Decisión

- Manifiestos Kustomize en `k8s/`: Deployments con sondas, recursos, contexto sin root y actualización progresiva; HPA; PDB; NetworkPolicies de denegación por defecto; Oracle como StatefulSet privado en el 1521.
- `CandadoProgramador` toma la fila de la subetapa con `SELECT … FOR UPDATE SKIP LOCKED` y anota `ultima_ejecucion` y `ejecutado_por`. Las demás réplicas la saltan.
- La validación es `kubectl apply --dry-run=client` y `kubeconform`. Eso prueba YAML válido, no un despliegue.

## Consecuencias

- No hace falta un líder externo (ShedLock, ZooKeeper): basta Oracle.
- Desplegar en el clúster de la cooperativa requiere el clúster, el controlador de Ingress con TLS 1.3, el certificado y los secretos: bloqueo externo.

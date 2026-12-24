# Kubernetes · PJL Crédito (SAD v2.1.0 §9, vista física)

Namespace `pjl-credito` (Pod Security «restricted»). Kustomize, sin Helm.

| Componente | Tipo | Réplicas | Servicio | Sondas |
|---|---|---|---|---|
| `web-trx` (Angular 22) | Deployment | 2 | ClusterIP :80 → 8080 | `/healthz` |
| `app-socio` (React 19 PWA) | Deployment | 2 | ClusterIP :80 → 8080 | `/healthz` |
| `core-api` (Groovy/Spring Boot) | Deployment + HPA | 2–4 (CPU 70 %) | ClusterIP :8080 | `/actuator/health/liveness`, `/readiness` |
| `scoring-ml` (FastAPI/XGBoost) | Deployment + HPA | 2–6 (CPU 70 %) | ClusterIP :8000 | `/salud/live`, `/salud/ready` |
| `oracle` (dev/UAT) | StatefulSet | 1 | ClusterIP :1521 (privado) | `healthcheck.sh` |
| `pjl-ingress` | Ingress (nginx) | — | TLS `pjl-tls`, HSTS (la CSP la envía cada servicio) | `/api/*` → core-api |

Todos los pods: usuario no root, `readOnlyRootFilesystem` (salvo Oracle), `capabilities: drop ALL`, seccomp
`RuntimeDefault`, requests/limits, `RollingUpdate` con `maxUnavailable: 0` y `revisionHistoryLimit: 5`.
NetworkPolicies: todo denegado; ingress-nginx → SPAs/core-api; core-api → scoring-ml (8000) y Oracle (1521);
scoring-ml sin salida. PDB `minAvailable: 1` por componente.

## Secretos (no se versionan)

```bash
cp secretos.ejemplo.env secretos.env   # completar; secretos.env está en .gitignore
kubectl -n pjl-credito create secret generic pjl-credito-secretos --from-env-file=secretos.env
kubectl -n pjl-credito create secret tls pjl-tls --cert=tls.crt --key=tls.key
```
[Objetivo] En el clúster institucional: External Secrets / Vault y certificados de la CA de la cooperativa.

## Verificación y despliegue

Sobre una base **existente**, antes de aplicar los manifiestos ejecuta las migraciones pendientes y su validación
(`database/migraciones/README.md`): la imagen nueva de Oracle no actualiza un PVC con datos. Sin
`2026-12-19_bloqueo_acceso.sql` nadie puede ingresar, y la sonda de disponibilidad no lo detecta. Actualiza `app-socio`
antes que `core-api`: los correos de bloqueo enlazan a su pantalla `/desbloquear`.

```bash
kubectl apply --dry-run=client -k dev/pjl-credito/k8s/     # validación del YAML (no es un despliegue)
kubectl apply -k dev/pjl-credito/k8s/                      # requiere clúster, ingress-nginx y los secretos
kubectl -n pjl-credito rollout status deploy/core-api
kubectl -n pjl-credito rollout undo deploy/core-api        # rollback a la revisión anterior
```
La versión de las imágenes se fija con `kustomize edit set image pjl-credito-core-api=…:<tag>` (el release).

## Estado

- Validado: `kubectl apply --dry-run=client -k` (26 objetos) y kubeconform.
- **Desplegado y verificado en un clúster kind local** (`deployments/kind-local/`, con un overlay de perfil
  simulador): topología y réplicas, Ingress con TLS 1.3 (TLS 1.2 rechazado), NetworkPolicies aplicadas por el CNI,
  autorrecuperación, rolling update sin cortes, rollback, persistencia de Oracle en el PVC, HPA bajo carga y E2E
  contra core-api desplegado. Resultado en `docs/compliance/09-informe-infraestructura.md`. **No es el clúster
  institucional**: el despliegue allí sigue pendiente.
- `oracle-0` lleva el initContainer `base-inicial`: en un PVC vacío copia la base precreada de la imagen
  (`/opt/oracle/oradata`) una sola vez, con una marca. Sin él, el arranque sobre un PVC nuevo fallaba con ORA-01081
  (detectado en kind). Nunca sobrescribe un volumen con datos.
- `ingress-nginx-tls13.yaml`: TLS 1.3 y HSTS se fijan en el controlador (namespace de plataforma), con los snippets
  deshabilitados; las cabeceras de seguridad las envía cada servicio. Probado en kind con ingress-nginx
  controller-v1.15.1 (2026-12-21): TLS 1.2 rechazado, TLS 1.3 aceptado, y HSTS y CSP en `/` y en `/api`.
- `oracle` es para dev/UAT con datos sintéticos. [Objetivo] Producción: base institucional con TDE y RMAN;
  el Service `oracle` se reemplaza por uno sin selector con su EndpointSlice (overlay de producción).
- El expediente usa un PVC `ReadWriteMany`; [Objetivo] nube privada / almacenamiento de objetos.

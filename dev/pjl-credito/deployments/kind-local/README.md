# Verificación local del despliegue en Kubernetes (kind)

Clúster **desechable** para comprobar que `k8s/` funciona de verdad (SAD v2.1.0 §9): no es producción ni UAT
institucional, y no reemplaza la verificación en el clúster de la cooperativa. Usa el perfil «simulador»: las
integraciones externas son simuladas, no reales.

| Pieza | Versión probada |
|---|---|
| kind | v0.33.0 (nodo `kindest/node` v1.37.0, CNI kindnet con NetworkPolicy) |
| ingress-nginx | controller-v1.15.1 (proveedor kind) + `k8s/ingress-nginx-tls13.yaml` |
| metrics-server | v0.9.1 con `--kubelet-insecure-tls` (solo kind) |

## Pasos (desde `dev/pjl-credito`)

```bash
export KUBECONFIG=$PWD/.kind-kubeconfig            # kubeconfig propio: no toca el del equipo
kind create cluster --name pjl-v210-verif --config deployments/kind-local/kind-cluster.yaml --kubeconfig "$KUBECONFIG"
kubectl apply -f https://raw.githubusercontent.com/kubernetes/ingress-nginx/controller-v1.15.1/deploy/static/provider/kind/deploy.yaml
kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/download/v0.9.1/components.yaml
kubectl -n kube-system patch deploy metrics-server --type=json \
  -p '[{"op":"add","path":"/spec/template/spec/containers/0/args/-","value":"--kubelet-insecure-tls"}]'
kubectl apply -f k8s/ingress-nginx-tls13.yaml && kubectl -n ingress-nginx rollout restart deploy/ingress-nginx-controller

# Imágenes locales (las mismas del docker-compose) con el tag 2.1.0-local
docker build -t pjl-credito-core-api:2.1.0-local --build-context shared-core-security=shared/core-security core-api
docker build -t pjl-credito-scoring-ml:2.1.0-local scoring-ml
docker build -t pjl-credito-web-trx:2.1.0-local web-trx
docker build -t pjl-credito-app-socio:2.1.0-local app-socio
docker build -t pjl-credito-oracle:2.1.0-local database
for i in core-api scoring-ml web-trx app-socio oracle; do kind load docker-image pjl-credito-$i:2.1.0-local --name pjl-v210-verif; done

# Secretos generados en el momento (nunca en Git): claves aleatorias, RSA 2048 para JWT y certificado autofirmado
kubectl apply -f k8s/namespace.yaml
kubectl -n pjl-credito create secret generic pjl-credito-secretos \
  --from-literal=ORACLE_PASSWORD=… --from-literal=PJL_DB_PASSWORD=… \
  --from-file=PJL_JWT_CLAVE_PRIVADA=jwt.key --from-file=PJL_JWT_CLAVE_PUBLICA=jwt.pub
kubectl -n pjl-credito create secret tls pjl-tls --cert=tls.crt --key=tls.key   # SAN: trx/socio.pjl-credito.coop

kubectl apply -k deployments/kind-local
PJL_E2E_ORACLE_CONEXION='SCORE_PJL/<PJL_DB_PASSWORD>@//localhost:1521/FREEPDB1' bash deployments/kind-local/verificar.sh
bash deployments/kind-local/verificar.sh --solo-red                              # solo topología, TLS y red (≈ 1 min)
kind delete cluster --name pjl-v210-verif                                        # al terminar
```

`verificar.sh` comprueba con tráfico y fallos reales (no solo el YAML): topología y réplicas, Ingress con TLS 1.3
(y rechazo de TLS 1.2), cabeceras, NetworkPolicies aplicadas por el CNI, autorrecuperación de los cuatro servicios,
rolling update sin cortes, rollback, persistencia de Oracle y del expediente en sus PVC, escalamiento del HPA bajo carga, ausencia de Redis y las
pruebas E2E (`tests/e2e/`) contra core-api desplegado, incluido el candado del programador entre réplicas. Solo se ejecuta con un contexto `kind-*`.

## Diferencias del overlay frente a `k8s/` (y por qué)

- Imágenes `*:2.1.0-local` cargadas en el nodo (no se publica nada en un registro).
- `SPRING_PROFILES_ACTIVE=simulador`, `PJL_ENTORNO=uat-local` y sin URLs del ESB: los simuladores corren dentro de
  core-api (GuardiaSimulador impide este perfil en producción).
- PVC del expediente en `ReadWriteOnce`: el aprovisionador local-path de kind no ofrece RWX.
- Límite de recursos del nodo local (Docker Desktop con 8 GB): con el HPA al máximo, algunos pods quedan Pending
  hasta que otros liberan memoria. En el clúster institucional el dimensionamiento es otro.

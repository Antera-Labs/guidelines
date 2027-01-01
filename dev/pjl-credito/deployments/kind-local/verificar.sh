#!/usr/bin/env bash
# Verificación REAL del despliegue de PJL Crédito en un clúster kind local (SAD v2.1.0 §9; directiva §4).
# No sustituye al clúster institucional: comprueba que los manifiestos de k8s/ funcionan de verdad.
#
# Requisitos (ver README.md de esta carpeta): clúster de kind-cluster.yaml, ingress-nginx (proveedor kind) con
# k8s/ingress-nginx-tls13.yaml, metrics-server, imágenes *:2.1.0-local cargadas, secretos creados y
#   kubectl apply -k deployments/kind-local
# Uso (desde dev/pjl-credito):
#   KUBECONFIG=<kubeconfig del clúster de prueba> PJL_E2E_ORACLE_CONEXION='SCORE_PJL/<clave>@//localhost:1521/FREEPDB1' \
#     bash deployments/kind-local/verificar.sh 2>&1 | tee docs/compliance/evidencias/k8s-kind-<fecha>.log
# Con --solo-red termina tras el punto 3 (topología, Ingress/TLS y NetworkPolicies; no necesita PJL_E2E_ORACLE_CONEXION).
# Sale con 1 si alguna comprobación falla. Los valores de los secretos nunca se imprimen.
set -uo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash (Windows): no reescribir /nolog ni otros argumentos de kubectl
cd "$(dirname "$0")/../.." || exit 2
SOLO_RED=no
case "${1:-}" in
  '') ;;
  --solo-red) SOLO_RED=si ;;
  *) echo "Uso: verificar.sh [--solo-red]" >&2; exit 2 ;;
esac
# Elimina pods y provoca fallos a propósito: solo en un clúster kind, nunca en otro contexto
case "$(kubectl config current-context 2>/dev/null)" in
  kind-*) ;;
  *) echo "El contexto actual no es un clúster kind desechable: no se ejecuta." >&2; exit 2 ;;
esac
NS=pjl-credito
H=trx.pjl-credito.coop
HS=socio.pjl-credito.coop
P=18443
RES=(--resolve "$H:$P:127.0.0.1" --resolve "$HS:$P:127.0.0.1" --resolve "$H:18480:127.0.0.1")
PF_PUERTO=18090
N_OK=0
N_FALLA=0

ok() { echo "[OK ] $1${2:+ — $2}"; N_OK=$((N_OK + 1)); }
falla() { echo "[FALLA] $1${2:+ — $2}"; N_FALLA=$((N_FALLA + 1)); }
comprobar() { local nombre=$1 detalle=$2; shift 2; if "$@"; then ok "$nombre" "$detalle"; else falla "$nombre" "$detalle"; fi; }
k() { kubectl -n "$NS" "$@"; }
seccion() { echo; echo "== $1 ($(date -u +%H:%M:%SZ))"; }
codigo() { curl -sk "${RES[@]}" -o /dev/null -w '%{http_code}' "$@"; }

# Pod de prueba que no recibe tráfico (readiness siempre falsa) con la etiqueta indicada; usa la imagen de
# scoring-ml (Python, ya cargada en el nodo) y cumple Pod Security «restricted».
pod_prueba() {
  local nombre=$1 etiqueta=$2
  k delete pod "$nombre" --ignore-not-found --wait=true >/dev/null
  k run "$nombre" --image=pjl-credito-scoring-ml:2.1.0-local --restart=Never \
    --labels="app.kubernetes.io/name=$etiqueta,pjl-verificacion=si" --overrides="{
      \"spec\": {\"automountServiceAccountToken\": false,
        \"securityContext\": {\"runAsNonRoot\": true, \"runAsUser\": 10001, \"seccompProfile\": {\"type\": \"RuntimeDefault\"}},
        \"containers\": [{\"name\": \"$nombre\", \"image\": \"pjl-credito-scoring-ml:2.1.0-local\", \"command\": [\"sleep\", \"1800\"],
          \"readinessProbe\": {\"exec\": {\"command\": [\"false\"]}, \"periodSeconds\": 30},
          \"resources\": {\"requests\": {\"cpu\": \"50m\", \"memory\": \"64Mi\"}, \"limits\": {\"cpu\": \"1\", \"memory\": \"256Mi\"}},
          \"securityContext\": {\"allowPrivilegeEscalation\": false, \"capabilities\": {\"drop\": [\"ALL\"]}}}]}}" >/dev/null
  k wait --for=jsonpath='{.status.phase}'=Running "pod/$nombre" --timeout=120s >/dev/null
}
# Resultado del intento desde el pod: conecta, bloqueado o dns. Vacío = el pod no pudo ejecutar la prueba.
# Así, un pod caído o un nombre que no resuelve no pasan por «bloqueado».
intento() {
  k exec "$1" -- python -c "
import socket
try: destino = socket.getaddrinfo('$2', $3, socket.AF_INET, socket.SOCK_STREAM)[0][4]
except OSError: print('dns')
else:
    try: socket.create_connection(destino, 3).close(); print('conecta')
    except OSError: print('bloqueado')" 2>/dev/null | tr -d '\r'
}
conecta() { [[ "$(intento "$@")" = conecta ]]; }
bloqueado() { [[ "$(intento "$@")" = bloqueado ]]; }
resumen() { echo; echo "Resultado: $N_OK correctas, $N_FALLA fallidas · $(date -u +%FT%TZ)"; [[ "$N_FALLA" = 0 ]]; }

# Clave de las cuentas de demostración (datos sintéticos), publicada por /auth/demo solo en el perfil simulador
DEMO_CLAVE=$(curl -sk "${RES[@]}" "https://$H:$P/api/v1/auth/demo" | python3 -c "import json,sys;print(json.load(sys.stdin)['clave'])")

# ------------------------------------------------------------------ 1. topología
seccion "1. Namespace, réplicas, servicios, configuración"
comprobar "Namespace pjl-credito con Pod Security restricted" "" \
  test "$(kubectl get ns $NS -o jsonpath='{.metadata.labels.pod-security\.kubernetes\.io/enforce}')" = restricted
for spec in "web-trx 2 80" "app-socio 2 80" "core-api 2 8080" "scoring-ml 2 8000"; do
  # shellcheck disable=SC2086  # separar la especificación en palabras es intencional
  set -- $spec
  listos=$(k get deploy "$1" -o jsonpath='{.status.readyReplicas}')
  puerto=$(k get svc "$1" -o jsonpath='{.spec.ports[0].port}')
  tipo=$(k get svc "$1" -o jsonpath='{.spec.type}')
  comprobar "$1: ≥ $2 réplicas listas, Service $tipo:$puerto" "listas=$listos" \
    test "${listos:-0}" -ge "$2" -a "$puerto" = "$3" -a "$tipo" = ClusterIP
done
comprobar "oracle: StatefulSet 1/1 y Service privado ClusterIP:1521" "" \
  test "$(k get sts oracle -o jsonpath='{.status.readyReplicas}')" = 1 -a "$(k get svc oracle -o jsonpath='{.spec.type}:{.spec.ports[0].port}')" = ClusterIP:1521
comprobar "Ningún Service NodePort/LoadBalancer en el namespace (solo el Ingress expone)" "" \
  test -z "$(k get svc -o jsonpath='{range .items[*]}{.spec.type}{"\n"}{end}' | grep -v ClusterIP)"
hpa_api=$(k get hpa core-api -o jsonpath='{.spec.minReplicas}-{.spec.maxReplicas}')
hpa_ml=$(k get hpa scoring-ml -o jsonpath='{.spec.minReplicas}-{.spec.maxReplicas}')
comprobar "HPA core-api 2–4 y scoring-ml 2–6" "$hpa_api / $hpa_ml" test "$hpa_api" = 2-4 -a "$hpa_ml" = 2-6
comprobar "metrics-server entrega métricas de CPU al HPA" "$(k get hpa core-api -o jsonpath='{.status.currentMetrics[0].resource.current.averageUtilization}') %" \
  test -n "$(k get hpa core-api -o jsonpath='{.status.currentMetrics[0].resource.current.averageUtilization}')"
claves=$(k get secret pjl-credito-secretos -o jsonpath='{.data}' | python3 -c "import json,sys;print(' '.join(sorted(json.load(sys.stdin))))")
comprobar "Secret pjl-credito-secretos con las claves esperadas (solo nombres)" "$claves" \
  test "$claves" = "ORACLE_PASSWORD PJL_APP_PASSWORD PJL_DB_PASSWORD PJL_JWT_CLAVE_PRIVADA PJL_JWT_CLAVE_PUBLICA PJL_SCORING_ML_SECRETO"
comprobar "ConfigMap core-api-config: perfil simulador (UAT local), Redis deshabilitado" "" \
  test "$(k get cm core-api-config -o jsonpath='{.data.SPRING_PROFILES_ACTIVE}:{.data.PJL_CACHE_REDIS_HABILITADO}')" = simulador:false
comprobar "Sin Redis en el clúster (ni pods ni servicios)" "" test -z "$(kubectl get pods,svc -A 2>/dev/null | grep -i redis)"
comprobar "Sondas declaradas en todos los contenedores de la aplicación" "" \
  test "$(k get deploy,sts -o jsonpath='{range .items[*].spec.template.spec.containers[*]}{.readinessProbe}{"|"}{.livenessProbe}{"\n"}{end}' | grep -c '^{.*}|{.*}$')" = 5

# ------------------------------------------------------------------ 2. Ingress y TLS
seccion "2. Ingress NGINX, TLS 1.3 y cabeceras"
comprobar "https://$H → web-trx 200" "" test "$(codigo "https://$H:$P/")" = 200
comprobar "https://$HS → app-socio 200" "" test "$(codigo "https://$HS:$P/")" = 200
comprobar "https://$H/api/* → core-api 200" "" test "$(codigo "https://$H:$P/api/v1/auth/demo")" = 200
comprobar "https://$HS/api/* → core-api 200" "" test "$(codigo "https://$HS:$P/api/v1/auth/demo")" = 200
comprobar "HTTP redirige a HTTPS (308)" "" test "$(codigo "http://$H:18480/")" = 308
cab=$(curl -skI "${RES[@]}" "https://$H:$P/")
for c in strict-transport-security content-security-policy x-frame-options x-content-type-options referrer-policy; do
  comprobar "Cabecera $c presente" "" grep -qi "^$c:" <<<"$cab"
done
cab_api=$(curl -sk "${RES[@]}" -D - -o /dev/null "https://$H:$P/api/v1/auth/demo")
for c in strict-transport-security content-security-policy x-frame-options x-content-type-options referrer-policy; do
  comprobar "Cabecera $c presente en /api" "" grep -qi "^$c:" <<<"$cab_api"
done
comprobar "Controlador sin snippets (directivas libres de nginx)" "" \
  test "$(kubectl -n ingress-nginx get cm ingress-nginx-controller -o jsonpath='{.data.allow-snippet-annotations}')" = false
t13=$(echo | openssl s_client -connect 127.0.0.1:$P -servername $H -tls1_3 2>/dev/null | grep -m1 -oE 'TLSv1\.3')
comprobar "TLS 1.3 aceptado" "${t13:-no}" test "$t13" = TLSv1.3
sal12=$(echo | openssl s_client -connect 127.0.0.1:$P -servername $H -tls1_2 2>&1)
t12=$(grep -cE 'Cipher is (ECDHE|AES|DHE)' <<<"$sal12")
alerta=$(grep -m1 -oiE 'alert protocol version' <<<"$sal12")   # rechazo del servidor, no un fallo de conexión
comprobar "TLS 1.2 rechazado por el servidor (solo TLS 1.3)" "negociaciones TLS 1.2=$t12 · ${alerta:-sin alerta}" test "$t12" = 0 -a -n "$alerta"
comprobar "scoring-ml y Oracle no tienen ruta en el Ingress" "" test -z "$(k get ingress -o yaml | grep -E 'name: (scoring-ml|oracle)')"

# ------------------------------------------------------------------ 3. NetworkPolicies aplicadas por el CNI
seccion "3. NetworkPolicies (se prueban con tráfico real, no solo el YAML)"
pod_prueba np-core core-api
pod_prueba np-intruso intruso
pod_prueba np-web web-trx
comprobar "Pod con etiqueta core-api → oracle:1521 permitido" "" conecta np-core oracle 1521
comprobar "Pod con etiqueta core-api → scoring-ml:8000 permitido" "" conecta np-core scoring-ml 8000
comprobar "Pod sin rol → oracle:1521 bloqueado" "" bloqueado np-intruso oracle 1521
comprobar "Pod con etiqueta web-trx → oracle:1521 bloqueado" "" bloqueado np-web oracle 1521
comprobar "Pod sin rol → scoring-ml:8000 bloqueado" "" bloqueado np-intruso scoring-ml 8000
comprobar "Pod sin rol → core-api:8080 bloqueado (solo entra el ingress)" "" bloqueado np-intruso core-api 8080
comprobar "Pod sin rol → web-trx:80 bloqueado" "" bloqueado np-intruso web-trx 80
ml_pod=$(k get pod -l app.kubernetes.io/name=scoring-ml -o jsonpath='{.items[0].metadata.name}')
comprobar "scoring-ml sin salida: no alcanza Oracle" "$ml_pod" bloqueado "$ml_pod" oracle 1521
comprobar "scoring-ml sin salida a Internet" "" bloqueado "$ml_pod" 1.1.1.1 443
k delete pod np-core np-intruso np-web --wait=false >/dev/null
if [[ "$SOLO_RED" = si ]]; then resumen; exit; fi

# ------------------------------------------------------------------ 4. autorrecuperación
seccion "4. Autorrecuperación de pods"
victima=$(k get pod -l app.kubernetes.io/name=core-api -o jsonpath='{.items[0].metadata.name}')
t0=$(date +%s)
k delete pod "$victima" --wait=false >/dev/null
sleep 3
k wait --for=condition=available deploy/core-api --timeout=300s >/dev/null
until [[ "$(k get deploy core-api -o jsonpath='{.status.readyReplicas}')" -ge 2 ]] 2>/dev/null; do sleep 2; [[ $(($(date +%s) - t0)) -gt 300 ]] && break; done
comprobar "core-api: pod eliminado → reemplazo listo" "$(($(date +%s) - t0)) s" test "$(k get deploy core-api -o jsonpath='{.status.readyReplicas}')" -ge 2
# Los demás servicios: se elimina un pod de cada uno mientras se consulta el servicio por su ruta real
recupera() {   # $1 = deployment · $2 = URL que debe seguir en 200 (vacía: se consulta desde un pod con etiqueta core-api)
  local nombre=$1 url=$2 pod malas=0 total=0 ini
  pod=$(k get pod -l "app.kubernetes.io/name=$nombre" -o jsonpath='{.items[0].metadata.name}')
  ini=$(date +%s)
  k delete pod "$pod" --wait=false >/dev/null
  while :; do
    total=$((total + 1))
    if [[ -n "$url" ]]; then [[ "$(codigo "$url")" = 200 ]] || malas=$((malas + 1)); else conecta np-recupera "$nombre" 8000 || malas=$((malas + 1)); fi
    if ! k get pod "$pod" >/dev/null 2>&1 && [[ "$(k get deploy "$nombre" -o jsonpath='{.status.readyReplicas}')" -ge 2 ]] 2>/dev/null; then break; fi
    [[ $(($(date +%s) - ini)) -gt 300 ]] && { malas=$((malas + 1000)); break; }
    sleep 0.5
  done
  comprobar "$nombre: pod eliminado → reemplazo listo y el servicio no se interrumpe" "$(($(date +%s) - ini)) s · $total consultas, $malas fallidas" test "$malas" = 0
}
recupera web-trx "https://$H:$P/"
recupera app-socio "https://$HS:$P/"
pod_prueba np-recupera core-api
recupera scoring-ml ""
k delete pod np-recupera --wait=false >/dev/null
ml_pod=$(k get pod -l app.kubernetes.io/name=scoring-ml -o jsonpath='{.items[0].metadata.name}')
antes=$(k get pod "$ml_pod" -o jsonpath='{.status.containerStatuses[0].restartCount}')
# SIGKILL a PID 1 desde su propio espacio de nombres se ignora; SIGTERM detiene uvicorn y el kubelet lo reinicia
k exec "$ml_pod" -- python -c "import os,signal; os.kill(1, signal.SIGTERM)" >/dev/null 2>&1 || true
sleep 5
k wait --for=condition=ready "pod/$ml_pod" --timeout=180s >/dev/null
despues=$(k get pod "$ml_pod" -o jsonpath='{.status.containerStatuses[0].restartCount}')
comprobar "scoring-ml: proceso caído → kubelet reinicia el contenedor y vuelve a Ready" "reinicios $antes → $despues" test "$despues" -gt "$antes"

# ------------------------------------------------------------------ 5. rolling update sin cortes y rollback
seccion "5. Rolling update sin cortes y rollback"
sonda=$(mktemp)
( fin=$(($(date +%s) + 600)); while [[ ! -f "$sonda.fin" && "$(date +%s)" -lt $fin ]]; do
    codigo "https://$H:$P/api/v1/auth/demo" >>"$sonda"; echo >>"$sonda"; sleep 0.2; done ) &
k rollout restart deploy/core-api >/dev/null
k rollout status deploy/core-api --timeout=420s >/dev/null
sleep 5; touch "$sonda.fin"; wait
total=$(grep -c . "$sonda"); malas=$(grep -vc '^200$' "$sonda")
comprobar "Rolling update de core-api sin respuestas fallidas (maxUnavailable 0, preStop, readiness)" "$total peticiones, $malas no-200" test "$malas" = 0 -a "$total" -gt 20
rm -f "$sonda" "$sonda.fin"
k set image deploy/web-trx web-trx=pjl-credito-web-trx:no-existe >/dev/null
k rollout status deploy/web-trx --timeout=45s >/dev/null 2>&1
atascado=$?
comprobar "Imagen inexistente: el rollout no avanza y web-trx sigue sirviendo (200)" "rollout=$atascado" test "$atascado" != 0 -a "$(codigo "https://$H:$P/")" = 200
k rollout undo deploy/web-trx >/dev/null
k rollout status deploy/web-trx --timeout=180s >/dev/null
comprobar "rollout undo restaura la imagen anterior" "$(k get deploy web-trx -o jsonpath='{.spec.template.spec.containers[0].image}')" \
  test "$(k get deploy web-trx -o jsonpath='{.spec.template.spec.containers[0].image}')" = pjl-credito-web-trx:2.1.0-local

# ------------------------------------------------------------------ 6. persistencia de Oracle
seccion "6. Persistencia de Oracle (PVC)"
sql() { k exec -i oracle-0 -c oracle -- sqlplus -S /nolog <<<"CONNECT $PJL_E2E_ORACLE_CONEXION
SET HEADING OFF FEEDBACK OFF PAGESIZE 0
$1;
EXIT" | tr -d ' \r\t' | grep -v '^$' | head -1; }
marca="K8S-PERSISTENCIA-$(date +%s)"
sql "INSERT INTO tb_auditoria (usuario, accion, entidad, detalle) VALUES ('verificacion','PRUEBA_PERSISTENCIA','K8S','$marca');
COMMIT" >/dev/null
antes=$(sql "SELECT COUNT(*) FROM tb_solicitud_credito")
k delete pod oracle-0 --wait=true >/dev/null
k wait --for=condition=ready pod/oracle-0 --timeout=600s >/dev/null
despues=$(sql "SELECT COUNT(*) FROM tb_solicitud_credito")
hallada=$(sql "SELECT COUNT(*) FROM tb_auditoria WHERE detalle = '$marca'")
reinicio=$(k logs oracle-0 -c oracle | grep -c 'first database startup')
comprobar "Oracle reinicia sobre el mismo PVC: datos intactos y sin reinicializar la base" \
  "solicitudes $antes → $despues · marca=$hallada · reinicializaciones=$reinicio" test "$antes" = "$despues" -a "$hallada" = 1 -a "$reinicio" = 0
login_bd() { codigo -X POST -H 'Content-Type: application/json' --data "{\"usuario\":\"pespinosa\",\"clave\":\"$DEMO_CLAVE\",\"app\":\"web\"}" "https://$H:$P/api/v1/auth/login"; }
for i in $(seq 1 60); do [[ "$(login_bd)" = 200 ]] && break; sleep 5; done
comprobar "core-api se reconecta a Oracle tras el reinicio (inicio de sesión contra la base)" "" test "$(login_bd)" = 200

# Expediente digital: volumen compartido por las réplicas de core-api; se eliminan todas
api_pods() { k get pod -l app.kubernetes.io/name=core-api -o jsonpath='{.items[*].metadata.name}'; }
exp_dir=$(k get deploy core-api -o jsonpath='{.spec.template.spec.containers[0].volumeMounts[?(@.name=="expediente")].mountPath}')
# shellcheck disable=SC2207  # nombres de pods sin espacios
viejos=($(api_pods))
k exec "${viejos[0]}" -- sh -c "echo '$marca' > '$exp_dir/verificacion-k8s.txt'"
comprobar "El expediente es el mismo volumen en las réplicas de core-api" "$exp_dir" \
  test "$(k exec "${viejos[1]}" -- cat "$exp_dir/verificacion-k8s.txt" | tr -d '\r')" = "$marca"
k delete pod "${viejos[@]}" --wait=true >/dev/null
k rollout status deploy/core-api --timeout=420s >/dev/null
nuevo=$(k get pod -l app.kubernetes.io/name=core-api -o jsonpath='{.items[0].metadata.name}')
comprobar "El expediente persiste al eliminar todas las réplicas de core-api" "${viejos[0]} → $nuevo" \
  test "$nuevo" != "${viejos[0]}" -a "$(k exec "$nuevo" -- cat "$exp_dir/verificacion-k8s.txt" | tr -d '\r')" = "$marca"
k exec "$nuevo" -- rm -f "$exp_dir/verificacion-k8s.txt"

# ------------------------------------------------------------------ 7. HPA bajo carga
seccion "7. Escalamiento horizontal bajo carga"
# El punto 6 eliminó todas las réplicas: el Ingress puede responder 503 unos segundos y dejaría la carga sin arrancar
for _ in $(seq 1 60); do [[ "$(codigo "https://$H:$P/api/v1/auth/demo")" = 200 ]] && break; sleep 1; done
python3 -I - "$H" "$P" "$DEMO_CLAVE" <<'PY' &
import json, ssl, sys, threading, time, urllib.request
host, puerto, clave = sys.argv[1], sys.argv[2], sys.argv[3]
ctx = ssl._create_unverified_context()
fin = time.time() + 240
demo = json.load(urllib.request.urlopen(urllib.request.Request(f"https://127.0.0.1:{puerto}/api/v1/auth/demo", headers={"Host": host}), context=ctx, timeout=20))
# Cuentas distintas, como en la realidad
cuentas = [p["usuario"] for p in demo["personal"]]
def golpe(usuario):
    cuerpo = json.dumps({"usuario": usuario, "clave": clave, "app": "web"}).encode()
    while time.time() < fin:
        req = urllib.request.Request(f"https://127.0.0.1:{puerto}/api/v1/auth/login", data=cuerpo, method="POST",
                                     headers={"Host": host, "Content-Type": "application/json"})
        try:
            urllib.request.urlopen(req, context=ctx, timeout=20).read()
        except Exception:
            pass
hilos = [threading.Thread(target=golpe, args=(cuentas[i % len(cuentas)],)) for i in range(24)]
[h.start() for h in hilos]; [h.join() for h in hilos]
PY
carga_api=$!
pod_prueba carga-ml core-api
secreto_ml=$(k get secret pjl-credito-secretos -o jsonpath='{.data.PJL_SCORING_ML_SECRETO}' | base64 -d)
# El secreto entra por la entrada estándar: no queda en los argumentos del proceso
printf '%s' "$secreto_ml" | k exec -i carga-ml -- python -c "
import json,sys,threading,time,urllib.request
s=sys.stdin.read()
fin=time.time()+240
b=json.dumps({'edad':40,'monto':5000,'plazoMeses':24,'cuota':255.0,'segmento':'MICROCREDITO','estadoCivil':'CASADO','garantia':'A11','dependencia':'INDEPENDIENTE','provincia':'LOJA'}).encode()
def g():
    while time.time()<fin:
        try: urllib.request.urlopen(urllib.request.Request('http://scoring-ml:8000/v1/pd',data=b,headers={'Content-Type':'application/json','X-PJL-Secreto':s}),timeout=10).read()
        except Exception: pass
[threading.Thread(target=g).start() for _ in range(16)]
" >/dev/null 2>&1 &
carga_ml=$!
max_api=2; max_ml=2
for i in $(seq 1 20); do
  sleep 15
  r_api=$(k get hpa core-api -o jsonpath='{.status.desiredReplicas}'); r_ml=$(k get hpa scoring-ml -o jsonpath='{.status.desiredReplicas}')
  u_api=$(k get hpa core-api -o jsonpath='{.status.currentMetrics[0].resource.current.averageUtilization}')
  u_ml=$(k get hpa scoring-ml -o jsonpath='{.status.currentMetrics[0].resource.current.averageUtilization}')
  echo "   t+$((i * 15))s core-api cpu=${u_api}% réplicas=$r_api · scoring-ml cpu=${u_ml}% réplicas=$r_ml"
  [[ "${r_api:-0}" -gt "$max_api" ]] && max_api=$r_api
  [[ "${r_ml:-0}" -gt "$max_ml" ]] && max_ml=$r_ml
done
wait $carga_api $carga_ml 2>/dev/null
comprobar "HPA core-api escala bajo carga (máx. 4)" "réplicas máximas=$max_api" test "$max_api" -gt 2 -a "$max_api" -le 4
comprobar "HPA scoring-ml escala bajo carga (máx. 6)" "réplicas máximas=$max_ml" test "$max_ml" -gt 2 -a "$max_ml" -le 6
listos=$(k get deploy core-api -o jsonpath='{.status.readyReplicas}/{.status.replicas}')
echo "   core-api listos/actuales al terminar la carga: $listos (los pods que no caben quedan Pending: límite del nodo local)"
k delete pod carga-ml --wait=false >/dev/null

# ------------------------------------------------------------------ 8. E2E sobre Kubernetes
seccion "8. Pruebas E2E contra core-api desplegado en Kubernetes (una sola batería, sin omisiones)"
# Cada port-forward usa un puerto nuevo: en Windows, matar el bash que lo lanzó no siempre detiene kubectl.exe,
# y uno viejo atado a un pod ya reemplazado daría «Remote end closed connection».
abrir_pf() {   # $1 = destino (svc/core-api o pod/<nombre>); deja el puerto en PF_PUERTO y el proceso en $pf
  PF_PUERTO=$((PF_PUERTO + 1))
  k port-forward "$1" "$PF_PUERTO:8080" >/dev/null 2>&1 &
  pf=$!
  for _ in $(seq 1 30); do
    curl -fs -o /dev/null "http://localhost:$PF_PUERTO/actuator/health/readiness" && return 0
    sleep 2
  done
  return 1
}
# Tras la carga del punto 7 el HPA reduce réplicas a los 5 minutos: se espera a que vuelva a su mínimo y a que no quede
# ningún pod apagándose. Si no, el port-forward puede atarse a una réplica que va a desaparecer.
espera_minimo() {
  for _ in $(seq 1 120); do
    [[ "$(k get deploy core-api -o jsonpath='{.spec.replicas}/{.status.readyReplicas}')" = 2/2 ]] && [[ "$(api_pods | wc -w)" = 2 ]] && return 0
    sleep 5
  done
  return 1
}
espera_minimo
# Toda la batería corre con crons rápidos de SD-06 y recuperación SD-03 corta (se revierten al final con rollout undo)
k set env deploy/core-api 'PJL_PROGRAMADOR_MONITOREO=*/15 * * * * *' 'PJL_PROGRAMADOR_PROVISIONES=5/15 * * * * *' \
  'PJL_PROGRAMADOR_CONSERVACION=10/15 * * * * *' \
  PJL_PROGRAMADOR_RECUPERACION_MS=20000 PJL_PROGRAMADOR_RECUPERACION_INICIO_MS=20000 >/dev/null
k rollout status deploy/core-api --timeout=600s >/dev/null
comprobar "core-api vuelve a su mínimo de 2 réplicas tras la carga, sin pods apagándose" "" espera_minimo
# shellcheck disable=SC2207  # nombres de pods sin espacios
listos=($(k get pod -l app.kubernetes.io/name=core-api -o jsonpath='{range .items[?(@.status.containerStatuses[0].ready==true)]}{.metadata.name}{" "}{end}'))
comprobar "Al menos 2 réplicas de core-api listas para la batería (una se matará en la prueba F)" "${listos[*]}" test "${#listos[@]}" -ge 2
abrir_pf "pod/${listos[0]}"; pf_api=$pf; API="http://localhost:$PF_PUERTO"
abrir_pf "pod/${listos[1]}"; pf_caida=$pf; API_CAIDA="http://localhost:$PF_PUERTO"
python3 -I tests/e2e/flujo_sad.py --api "$API" | sed 's/^/   /'
comprobar "E2E CU-01…CU-06 (flujo_sad.py) en Kubernetes" "" test "${PIPESTATUS[0]}" = 0
python3 -I tests/e2e/riesgos_sad.py --api "$API" --oracle-exec "kubectl -n $NS exec -i oracle-0 -c oracle --" \
  --k8s-namespace "$NS" --k8s-caida-pod "${listos[1]}" --api-caida "$API_CAIDA" --programador-rapido --sin-correo 2>&1 | tee /tmp/pjl-riesgos-k8s.$$ | sed 's/^/   /'
rc_riesgos=${PIPESTATUS[0]}
omitidas=$(grep -c '^\[OMITIDA\]' /tmp/pjl-riesgos-k8s.$$)
comprobar "E2E de riesgo A–M en Kubernetes (autorización, IDOR, cobranza, SD-06 con réplicas, respaldo GLM, caída y recuperación SD-03, concurrencia, novación, parámetros, ESB, asientos, auditoría, mora propia, garantía y contraoferta)" \
  "$(tail -1 /tmp/pjl-riesgos-k8s.$$)" test "$rc_riesgos" = 0 -a "$omitidas" = 0
rm -f /tmp/pjl-riesgos-k8s.$$
kill "$pf_api" "$pf_caida" 2>/dev/null
k rollout undo deploy/core-api >/dev/null
k rollout status deploy/core-api --timeout=600s >/dev/null
comprobar "rollout undo de core-api restaura la configuración sin crons rápidos" "" \
  test -z "$(k get deploy core-api -o jsonpath='{.spec.template.spec.containers[0].env[?(@.name=="PJL_PROGRAMADOR_MONITOREO")].value}')"

resumen

#!/usr/bin/env bash
# Reproduce LOCALMENTE (Docker) los jobs de .github/workflows/ci-cd.yml para dev/pjl-credito, con los mismos comandos.
# No es una corrida de GitHub Actions: no usa runners, secretos ni la red de GitHub, y no hace commit ni push.
# Uso (desde la raíz del repositorio):  bash dev/pjl-credito/tests/ci/reproducir_ci_local.sh 2>&1 | tee ci-local.log
# Por etapas (equipos con poca memoria): bash …/reproducir_ci_local.sh detect pipeline seguridad   (nombres: ver el final)
# Sale con 1 si algún job falla. El job «integracion» se reproduce aparte (pila Compose completa): ver doc 16.
set -uo pipefail
export MSYS_NO_PATHCONV=1
RAIZ="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$RAIZ" || exit 2
P=dev/pjl-credito
W="$(pwd -W 2>/dev/null || pwd)"
declare -a RES=()
PEDIDOS=" $* "
job() {   # job <nombre> <comando...>
  local nombre=$1; shift
  [ "$PEDIDOS" = "  " ] || [[ "$PEDIDOS" == *" $nombre "* ]] || return 0
  echo; echo "=================== job $nombre ($(date -u +%H:%M:%SZ))"
  # Sin «if "$@"»: dentro de una condición bash ignora el «set -e» de la función y una falla intermedia pasaría por OK.
  "$@"; local codigo=$?
  if [ "$codigo" = 0 ]; then RES+=("OK    $nombre"); else RES+=("FALLA $nombre ($codigo)"); fi
}
dk() { docker run --rm -v "$W:/repo" -w "/repo/${DIR:-}" "$@"; }

detect() {
  local salida; salida=$(mktemp)
  TODOS=true GITHUB_OUTPUT="$salida" bash devops/scripts/detect-projects.sh >/dev/null || return 1
  cat "$salida"
  grep -q "$P/app-nativa" "$salida" && grep -q "$P/core-api" "$salida" && grep -q "$P/scoring-ml" "$salida"
}
pipeline() {
  dk node:22-alpine node --test "devops/scripts/**/*.test.js" 2>&1 | tail -8
  [ "${PIPESTATUS[0]}" = 0 ] || return 1
  dk rhysd/actionlint:1.7.12 -color=false || return 1
  dk rhysd/actionlint:1.7.12 -color=false $P/.github/workflows/build-test.yml || return 1
  dk koalaman/shellcheck:v0.11.0 devops/*.sh devops/scripts/*.sh $P/deployments/kind-local/verificar.sh $P/tests/ci/reproducir_ci_local.sh $P/tests/dast/ejecutar_zap.sh $P/tests/database/migraciones_test.sh $P/tests/database/datos_prueba_test.sh
}
seguridad() { bash devops/scripts/archivos-sensibles.sh; }
ui() {
  local app ok=0
  for app in web-trx app-socio app-nativa; do
    echo "--- ui ($app)"
    # Copia sin node_modules dentro del contenedor: npm ci no toca los node_modules del equipo (binarios de Windows).
    docker run --rm -v "$W:/repo:ro" -v pjl-npm-cache:/root/.npm -e APP="$app" -e P="$P" node:22-alpine sh -c '
      mkdir -p /tmp/w && tar -C "/repo/$P" --exclude=node_modules -cf - "$APP" shared | tar -C /tmp/w -xf - && cd "/tmp/w/$APP" || exit 1
      apk add -q openssl >/dev/null 2>&1; npm ci --no-audit --no-fund --loglevel=error || exit 1
      t=test; if node -e "process.exit(require(\"./package.json\").scripts?.[\"test:coverage\"] ? 0 : 1)"; then t=test:coverage; fi
      for s in format:check lint typecheck $t; do
        if node -e "process.exit(require(\"./package.json\").scripts?.[\"$s\"] ? 0 : 1)"; then
          echo "npm run $s"; npm run -s "$s" || exit 1
        else echo "(sin script $s)"; fi
      done' 2>&1 | tail -25
    [ "${PIPESTATUS[0]}" = 0 ] || ok=1
  done
  return $ok
}
servicio() {
  DIR=$P/core-api dk -v pjl-gradle-cache:/home/gradle/.gradle gradle:8.14.3-jdk21 \
    ./gradlew test jacocoTestReport codenarcMain codenarcTest spotbugsMain --continue --no-daemon --console=plain -q 2>&1 | tail -15
  return "${PIPESTATUS[0]}"
}
python_ml() {
  dk -e PYTHONPATH=/repo/$P/scoring-ml -e PYTHONDONTWRITEBYTECODE=1 python:3.12-slim sh -c \
    "python -m pip install -q --disable-pip-version-check --root-user-action=ignore -r $P/scoring-ml/requirements-dev.txt && cd $P/scoring-ml && python -m pytest /repo/$P/tests/scoring-ml -q -p no:cacheprovider" 2>&1 | tail -6
  return "${PIPESTATUS[0]}"
}
producto() {
  ( cd $P || exit 1
    set -e
    ./scripts/run-tests.sh contrato
    while IFS= read -r copia; do cmp -s assets/tokens.css "$copia" || { echo "Difiere: $copia"; exit 1; }; done \
      < <(find web-trx app-socio -name tokens.css -not -path '*/node_modules/*')
    docker compose -f docker-compose.yml config -q
    python3 scripts/generar_contratos.py --verificar
    k8s="$(mkdir -p "${TMPDIR:-/tmp}/pjl-k8s" && cd "${TMPDIR:-/tmp}/pjl-k8s" && (pwd -W 2>/dev/null || pwd))"
    python3 tests/iac/validar_k8s.py --salida "$k8s"
    docker run --rm -v "$k8s:/w:ro" ghcr.io/yannh/kubeconform:v0.6.7 -strict -summary -kubernetes-version 1.33.0 /w
    python3 scripts/generar_bpmn.py --verificar
    python3 scripts/generar_diagramas_sad.py --verificar | tail -2
    python3 tests/iac/validar_bpmn.py | tail -3
    python3 tests/iac/validar_api_manager.py --kong | tail -3
    docker run --rm -v "$W:/repo:ro" -w "/repo/$P" -e PYTHONDONTWRITEBYTECODE=1 python:3.12-slim sh -c '
      pip install -q --disable-pip-version-check --root-user-action=ignore -r tests/scripts/requirements.txt &&
      python -m pytest tests/scripts -q -p no:cacheprovider' 2>&1 | tail -4
    [ "${PIPESTATUS[0]}" = 0 ] || exit 1
    python3 tests/observabilidad/verificar_observabilidad.py | tail -4
    tf() { docker run --rm -v "$(pwd -W 2>/dev/null || pwd)/iac/terraform:/w" -w /w hashicorp/terraform:1.13.5 "$@"; }
    tf fmt -check -recursive; tf init -backend=false -input=false >/dev/null; tf validate; tf test -test-directory=pruebas | tail -3
    # ANSIBLE_CONFIG explícito: en un montaje de Windows la carpeta es escribible por todos y Ansible ignora el ansible.cfg local.
    docker run --rm -v "$(pwd -W 2>/dev/null || pwd)/iac:/iac" -w /iac/ansible -e ANSIBLE_CONFIG=/iac/ansible/ansible.cfg python:3.12-slim sh -c '
      pip install -q --disable-pip-version-check --root-user-action=ignore -r requirements.txt >/dev/null &&
      ansible-galaxy collection install -r requirements.yml >/dev/null &&
      ansible-playbook --syntax-check -i inventarios/uat.example.yml oracle-institucional.yml &&
      ansible-lint --profile production' 2>&1 | tail -4
    exit "${PIPESTATUS[0]}"
  )
}

# Equivalente local de sast.yml: SpotBugs (bytecode) y Semgrep (TypeScript, Python, Groovy, Dockerfile).
# CodeQL no se reproduce aquí: su CLI no está licenciada para código privado fuera de GitHub (queda en DSO-01).
sast() {
  DIR=$P/core-api dk -v pjl-gradle-cache:/home/gradle/.gradle gradle:8.14.3-jdk21 \
    ./gradlew spotbugsMain --no-daemon --console=plain -q 2>&1 | tail -5
  [ "${PIPESTATUS[0]}" = 0 ] || return 1
  # --metrics=off: las reglas se descargan, el código no sale del equipo.
  docker run --rm -v "$W:/repo:ro" -w "/repo/$P" semgrep/semgrep:1.147.0 semgrep scan --metrics=off --quiet --error --severity ERROR \
    --config p/typescript --config p/python --config p/dockerfile --config p/java --exclude node_modules --exclude build --exclude dist . 2>&1 | tail -60
  return "${PIPESTATUS[0]}"
}
# Secretos en el árbol de trabajo (sin imprimir el valor hallado).
secretos() {
  docker run --rm -v "$W:/repo:ro" ghcr.io/gitleaks/gitleaks:v8.30.0 dir /repo --config /repo/.github/gitleaks.toml --redact --no-banner --max-target-megabytes 5 2>&1 | tail -40
  return "${PIPESTATUS[0]}"
}
# Equivalente local del job «imagen» de build.yml: mismo umbral, sin exclusiones.
imagenes() {
  local i ok=0
  for i in core-api scoring-ml web-trx app-socio oracle; do
    if docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v pjl-trivy-cache:/root/.cache aquasec/trivy:0.67.2 image \
      --quiet --scanners vuln --severity CRITICAL,HIGH --ignore-unfixed --exit-code 1 "pjl-credito-$i:2.1.0-local" >/dev/null 2>&1
    then echo "pjl-credito-$i: 0 CRITICAL / 0 HIGH con corrección"; else echo "pjl-credito-$i: CON HALLAZGOS o error"; ok=1; fi
  done
  return $ok
}

job detect detect
job pipeline pipeline
job seguridad seguridad
job secretos secretos
job producto producto
job ui ui                # web-trx, app-socio, app-nativa
job servicio servicio    # core-api
job python python_ml     # scoring-ml
job sast sast
job imagenes imagenes
echo; echo "=================== Resumen (reproducción local, no GitHub Actions)"
printf '%s\n' "${RES[@]}"
! grep -q '^FALLA' <<<"$(printf '%s\n' "${RES[@]}")"

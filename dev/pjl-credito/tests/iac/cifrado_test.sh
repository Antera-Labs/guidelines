#!/usr/bin/env bash
# Condición de salida de cifrado (iac/oracle/verificar-cifrado.sh) con sqlplus y lsnrctl sustituidos: comprueba la
# decisión, no una base real.   bash tests/iac/cifrado_test.sh
set -uo pipefail
GUION=$(cd "$(dirname "$0")/../../iac/oracle" && pwd)/verificar-cifrado.sh
T=$(mktemp -d)
trap 'rm -rf "${T:?}"' EXIT
FALLAS=0
cat >"$T/sqlplus" <<'S'
#!/usr/bin/env bash
cat >/dev/null
echo "WALLET_ABIERTO|${WALLET:-1}"; echo "SEGMENTOS|${SEGMENTOS:-40}"; echo "SIN_CIFRAR|${SIN_CIFRAR:-0}"
exit "${SQL_RC:-0}"
S
cat >"$T/lsnrctl" <<'S'
#!/usr/bin/env bash
echo 'Connecting to (DESCRIPTION=(ADDRESS=(PROTOCOL=TCP)(HOST=db)(PORT=1521)))'
echo 'Listening Endpoints Summary...'
for p in ${PUNTOS-tcps:10.0.0.5:2484}; do IFS=: read -r a b c <<<"$p"; echo "  (DESCRIPTION=(ADDRESS=(PROTOCOL=$a)(HOST=$b)(PORT=$c)))"; done
echo '  (DESCRIPTION=(ADDRESS=(PROTOCOL=tcps)(HOST=10.0.0.5)(PORT=5500))(Presentation=HTTP)(Session=RAW))'
S
chmod +x "$T/sqlplus" "$T/lsnrctl"
export PATH="$T:$PATH" PJL_ORACLE_PDB=PJLPDB PJL_DB_URL='jdbc:oracle:thin:@tcps://db:2484/PJL'
caso() {   # $1 nombre · $2 código esperado · resto: variables del caso
  local nombre=$1 esperado=$2 rc; shift 2
  env "$@" bash "$GUION" >"$T/salida" 2>&1; rc=$?
  if [ "$rc" = "$esperado" ]; then echo "[OK ] $nombre"; else echo "[FALLA] $nombre (código $rc)"; cat "$T/salida"; FALLAS=$((FALLAS + 1)); fi
}
caso "TDE y TCPS activos" 0 X=1
caso "TCP solo en loopback no estorba" 0 "PUNTOS=tcps:10.0.0.5:2484 tcp:127.0.0.1:1521"
caso "keystore cerrado" 1 WALLET=0
caso "un tablespace con datos sin cifrar" 1 SIN_CIFRAR=1
caso "esquema sin datos: no hay nada comprobado" 1 SEGMENTOS=0
caso "la consulta a la base falla" 1 SQL_RC=1
caso "sin TCPS (la consola HTTPS no cuenta)" 1 PUNTOS=
caso "TCP en claro abierto a la red" 1 "PUNTOS=tcps:10.0.0.5:2484 tcp:10.0.0.5:1521"
caso "la aplicación se conecta sin TCPS" 1 'PJL_DB_URL=jdbc:oracle:thin:@//db:1521/PJL'
caso "un destino de respaldo sin TCPS" 1 'PJL_DB_URL=jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST=a)(PORT=2484))(ADDRESS=(PROTOCOL=TCP)(HOST=b)(PORT=1521)))'
caso "TCPS sin comprobar el nombre del servidor" 1 'PJL_DB_URL=jdbc:oracle:thin:@tcps://db:2484/PJL?ssl_server_dn_match=false'
caso "descriptor con TCPS" 0 'PJL_DB_URL=jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL = TCPS)(HOST=a)(PORT=2484)))'
caso "sin la URL de la aplicación" 1 PJL_DB_URL=
caso "sin la PDB" 1 PJL_ORACLE_PDB=
echo
if [ "$FALLAS" -eq 0 ]; then echo Correcto; else echo "$FALLAS comprobaciones fallidas"; fi
exit "$((FALLAS > 0))"

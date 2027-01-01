#!/usr/bin/env bash
# Condición de salida a producción: TDE y TCPS activos. SOLO LECTURA. Sale con 1 si falta algo o si no puede comprobarlo.
# Se ejecuta en el servidor de la base, como su dueño (sqlplus / as sysdba y lsnrctl).
#   PJL_ORACLE_PDB   base de datos (PDB) donde está SCORE_PJL
#   PJL_DB_URL       la URL con la que se conecta core-api en ese entorno
# No cubre el espacio de deshacer ni el temporal, los respaldos ni el certificado que ve el cliente.
set -uo pipefail

fallas=0
falla() { echo "[FALLA] $1"; fallas=$((fallas + 1)); }
ok() { echo "[OK ] $1"; }

[[ "${PJL_ORACLE_PDB:-}" =~ ^[A-Za-z0-9_]+$ ]] || { echo "[FALLA] falta PJL_ORACLE_PDB"; exit 1; }

if salida=$(sqlplus -S -L / as sysdba <<SQL
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT FAILURE
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 200
ALTER SESSION SET CONTAINER = $PJL_ORACLE_PDB;
SELECT 'WALLET_ABIERTO|' || COUNT(*) FROM v\$encryption_wallet WHERE status = 'OPEN';
SELECT 'SEGMENTOS|' || COUNT(*) FROM dba_segments WHERE owner = 'SCORE_PJL';
SELECT 'SIN_CIFRAR|' || COUNT(*) FROM dba_tablespaces t WHERE t.encrypted <> 'YES' AND t.tablespace_name IN (
  SELECT tablespace_name FROM dba_segments WHERE owner = 'SCORE_PJL'
  UNION SELECT default_tablespace FROM dba_users WHERE username = 'SCORE_PJL');
EXIT
SQL
); then
  dato() { sed -n "s/^$1|\([0-9][0-9]*\).*/\1/p" <<<"$salida" | head -1; }
  wallet=$(dato WALLET_ABIERTO) segmentos=$(dato SEGMENTOS) sin_cifrar=$(dato SIN_CIFRAR)
  if ((${wallet:-0} > 0)); then ok "keystore de TDE abierto"; else falla "el keystore de TDE no está abierto"; fi
  if ((${segmentos:-0} > 0)) && [[ $sin_cifrar == 0 ]]; then
    ok "todos los tablespaces con datos de SCORE_PJL están cifrados"
  else
    falla "TDE no activo: tablespaces sin cifrar=${sin_cifrar:-?}, segmentos de SCORE_PJL=${segmentos:-?}"
  fi
else
  falla "no se pudo consultar la base: TDE sin comprobar"
fi

if estado=$(lsnrctl status); then
  # Solo los puntos de escucha de SQL*Net: la consola web (Presentation=HTTP) no sirve conexiones de la aplicación
  puntos=$(sed -n '/Listening Endpoints Summary/,$p' <<<"$estado" | grep -vi 'Presentation=HTTP' | tr '[:upper:]' '[:lower:]')
  if grep -q '(protocol=tcps)' <<<"$puntos"; then ok "el listener atiende TCPS"; else falla "el listener no atiende TCPS"; fi
  claros=$(grep '(protocol=tcp)' <<<"$puntos" | grep -Ev '\(host=(127\.0\.0\.1|localhost|::1)\)' || true)
  if [[ -z $claros ]]; then ok "sin TCP en claro hacia la red"; else falla "el listener atiende TCP en claro hacia la red:$claros"; fi
else
  falla "lsnrctl status falló: TCPS sin comprobar"
fi

# TCPS en todos los destinos y con el nombre del servidor comprobado (como GuardiaTransporte en core-api)
url=$(tr -d '[:space:]' <<<"${PJL_DB_URL:-}" | tr '[:upper:]' '[:lower:]')
if [[ $url == jdbc:oracle:thin:@tcps://* || $url =~ ^jdbc:oracle:thin:@\(.*protocol=tcps\) ]] &&
  ! grep -Eq 'protocol=tcp\)|[,;]tcp:|ssl_server_dn_match=(false|no|off)' <<<"$url"; then
  ok "core-api se conecta por TCPS"
else
  falla "PJL_DB_URL no usa TCPS en todos sus destinos o no comprueba el nombre del servidor"
fi

if ((fallas > 0)); then echo "CIFRADO NO ACTIVO: $fallas comprobaciones fallidas"; exit 1; fi
echo "CIFRADO ACTIVO: TDE y TCPS"

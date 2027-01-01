#!/usr/bin/env bash
# Respaldo lógico (Data Pump) del esquema, con conteos de filas y de objetos tomados en el mismo instante (SCN) que
# el volcado, y su comprobación al restaurar. Se ejecuta en el servidor de la base. No sustituye a RMAN: recupera
# hasta la última copia, no hasta un instante cualquiera.
#   PJL_ORACLE_ALIAS        alias con la credencial en el almacén de Oracle (mkstore): se conecta como /@alias
#   PJL_ORACLE_DIRECTORIO   objeto DIRECTORY de Oracle para Data Pump
#   PJL_ORACLE_VOLCADO_DIR  la carpeta del sistema a la que apunta ese objeto
#   PJL_ORACLE_ESQUEMA      por defecto SCORE_PJL
# y las variables de respaldar.sh (PJL_RESPALDO_COMPONENTES_EXTRA=expediente lo añade a la misma copia).
# El volcado en claro se borra al terminar.
# Uso: oracle.sh respaldar
#      oracle.sh restaurar <carpeta «oracle» que dejó restaurar.sh>   (sobre una base con el esquema vacío)
set -euo pipefail
# shellcheck source=comun.sh
source "$(dirname "$0")/comun.sh"

objetivos
requiere PJL_ORACLE_ALIAS PJL_ORACLE_DIRECTORIO PJL_ORACLE_VOLCADO_DIR
esquema=${PJL_ORACLE_ESQUEMA:-SCORE_PJL}
esquema=${esquema^^}
for v in "$PJL_ORACLE_ALIAS" "$PJL_ORACLE_DIRECTORIO" "$esquema"; do
  [[ $v =~ ^[A-Za-z0-9_.]+$ ]] || error "alias, directorio y esquema: solo letras, números, punto y guion bajo"
done
[[ -d $PJL_ORACLE_VOLCADO_DIR ]] || error "no existe PJL_ORACLE_VOLCADO_DIR"

sql() {
  {
    printf 'WHENEVER OSERROR EXIT FAILURE\nWHENEVER SQLERROR EXIT FAILURE\nCONNECT /@%s\n' "$PJL_ORACLE_ALIAS"
    printf 'SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 300 VERIFY OFF SERVEROUTPUT ON SIZE UNLIMITED\n'
    cat
    printf '\nEXIT\n'
  } | sqlplus -S -L /nolog | tr -d '\r'
}

# Conteos por tabla y por tipo de objeto; con un SCN, las filas tal como estaban en ese instante
conteos() {
  local instante=${1:+ AS OF SCN $1}
  sql <<SQL | grep -E '^(CONTEO|OBJETOS)\|'
DECLARE
  n NUMBER;
BEGIN
  FOR t IN (SELECT table_name FROM all_tables WHERE owner = '$esquema' AND temporary = 'N' AND nested = 'NO'
            AND secondary = 'N' ORDER BY table_name) LOOP
    EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM "$esquema"."' || t.table_name || '"$instante' INTO n;
    DBMS_OUTPUT.PUT_LINE('CONTEO|' || t.table_name || '|' || n);
  END LOOP;
  FOR o IN (SELECT object_type, status, COUNT(*) c FROM all_objects WHERE owner = '$esquema'
            AND object_type IN ('TABLE','VIEW','PACKAGE','PACKAGE BODY','TRIGGER','SEQUENCE','INDEX','PROCEDURE','FUNCTION')
            AND object_name NOT LIKE 'SYS\_%' ESCAPE '\' GROUP BY object_type, status ORDER BY 1, 2) LOOP
    DBMS_OUTPUT.PUT_LINE('OBJETOS|' || o.object_type || '|' || o.status || '|' || o.c);
  END LOOP;
END;
/
SQL
}

umask 077
etiqueta=pjl-$(date -u +%Y%m%dT%H%M%SZ)-$$
case "${1:-}" in
  respaldar)
    # En el mismo disco que el volcado: no se copia en claro a /tmp
    etapa=$(mktemp -d -p "$PJL_ORACLE_VOLCADO_DIR")
    trap 'rm -rf "${etapa:?}" "${PJL_ORACLE_VOLCADO_DIR:?}/${etiqueta:?}.dmp" "${PJL_ORACLE_VOLCADO_DIR:?}/${etiqueta:?}.log"' EXIT
    scn=$(echo "SELECT 'SCN|' || TIMESTAMP_TO_SCN(SYSTIMESTAMP) FROM dual;" | sql | sed -n 's/^SCN|\([0-9]*\).*/\1/p')
    [[ $scn =~ ^[0-9]+$ ]] || error "no se pudo leer el SCN de la base"
    conteos "$scn" >"$etapa/conteos.txt" || error "no se pudieron contar las tablas de $esquema"
    expdp "userid=/@$PJL_ORACLE_ALIAS" "schemas=$esquema" "directory=$PJL_ORACLE_DIRECTORIO" "dumpfile=$etiqueta.dmp" \
      "logfile=$etiqueta.log" "flashback_scn=$scn" || {
      tail -20 "$PJL_ORACLE_VOLCADO_DIR/$etiqueta.log" >&2 || true
      error "expdp falló"
    }
    mv "$PJL_ORACLE_VOLCADO_DIR/$etiqueta.dmp" "$etapa/volcado.dmp"
    PJL_RESPALDO_COMPONENTES="oracle ${PJL_RESPALDO_COMPONENTES_EXTRA:-}" PJL_ORACLE_VOLCADO_DIR=$etapa \
      bash "$(dirname "$0")/respaldar.sh"
    ;;
  restaurar)
    origen=${2:-}
    [[ -f $origen/volcado.dmp && -f $origen/conteos.txt ]] || error "uso: oracle.sh restaurar <carpeta con volcado.dmp y conteos.txt>"
    trap 'rm -f "${PJL_ORACLE_VOLCADO_DIR:?}/${etiqueta:?}.dmp"' EXIT
    cp "$origen/volcado.dmp" "$PJL_ORACLE_VOLCADO_DIR/$etiqueta.dmp"
    rc=0
    impdp "userid=/@$PJL_ORACLE_ALIAS" "schemas=$esquema" "directory=$PJL_ORACLE_DIRECTORIO" "dumpfile=$etiqueta.dmp" \
      "logfile=$etiqueta-imp.log" || rc=$?
    # 5 = terminó con avisos: deciden los conteos
    ((rc == 0 || rc == 5)) || error "impdp falló con código $rc (log $etiqueta-imp.log)"
    obtenido=$(conteos) || error "no se pudieron contar las tablas restauradas"
    diff "$origen/conteos.txt" <(printf '%s\n' "$obtenido") || error "los conteos restaurados no coinciden con los del respaldo"
    echo "Base restaurada: coinciden $(wc -l <"$origen/conteos.txt" | tr -d ' ') conteos (impdp terminó con código $rc)"
    ;;
  *) error "uso: oracle.sh respaldar | restaurar <carpeta>" ;;
esac

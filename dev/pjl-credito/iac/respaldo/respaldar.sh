#!/usr/bin/env bash
# Respaldo cifrado (AES-256) del expediente, el keystore de TDE y el volcado de Oracle, con la huella de cada archivo.
#   PJL_RESPALDO_COMPONENTES    cuáles: «expediente», «keystore» y/o «oracle» (separados por espacio)
#   PJL_EXPEDIENTE_DIR, PJL_KEYSTORE_DIR, PJL_ORACLE_VOLCADO_DIR   carpeta de cada uno (Oracle: usa oracle.sh)
#   PJL_RESPALDO_DESTINO        donde quedan las copias (otro disco o equipo; no se borra ninguna copia anterior)
#   PJL_RESPALDO_CLAVE_ARCHIVO  clave de cifrado; se custodia aparte de las copias (sin ella no se restaura)
#   PJL_RPO_HORAS, PJL_RTO_HORAS   objetivos aprobados por la cooperativa
# Uso: respaldar.sh                  crea una copia
#      respaldar.sh --comprobar-rpo  falla si la última copia es más antigua que el RPO
set -euo pipefail
# shellcheck source=comun.sh
source "$(dirname "$0")/comun.sh"

objetivos
requiere PJL_RESPALDO_DESTINO

if [[ "${1:-}" == --comprobar-rpo ]]; then
  reciente=$(find "$PJL_RESPALDO_DESTINO" -mindepth 2 -maxdepth 2 -path '*/pjl-*/manifiesto.gpg' \
    -mmin "-$((PJL_RPO_HORAS * 60))" 2>/dev/null | head -1) || reciente=""
  [[ -n $reciente ]] || error "no hay ninguna copia de las últimas $PJL_RPO_HORAS horas (RPO)"
  echo "RPO cumplido: ${reciente%/manifiesto.gpg}"
  exit 0
fi

requiere PJL_RESPALDO_COMPONENTES
clave
declare -A ORIGEN=([expediente]=${PJL_EXPEDIENTE_DIR:-} [keystore]=${PJL_KEYSTORE_DIR:-} [oracle]=${PJL_ORACLE_VOLCADO_DIR:-})
read -ra componentes <<<"$PJL_RESPALDO_COMPONENTES"
clave_real=$(realpath "$PJL_RESPALDO_CLAVE_ARCHIVO")
mkdir -p "$PJL_RESPALDO_DESTINO"
for c in "${componentes[@]}"; do
  [[ $c == expediente || $c == keystore || $c == oracle ]] || error "componente desconocido: $c"
  [[ -n ${ORIGEN[$c]} && -d ${ORIGEN[$c]} ]] || error "la carpeta de «$c» no existe o no está definida"
  [[ $clave_real != "$(realpath "${ORIGEN[$c]}")"/* ]] || error "la clave de cifrado está dentro de «$c»: se custodia aparte"
done
[[ $clave_real != "$(realpath "$PJL_RESPALDO_DESTINO")"/* ]] || error "la clave de cifrado está junto a las copias: se custodia aparte"

nombre=pjl-$(date -u +%Y%m%dT%H%M%SZ)
parcial=$PJL_RESPALDO_DESTINO/.$nombre.parcial
[[ ! -e $PJL_RESPALDO_DESTINO/$nombre ]] || error "ya existe $nombre"
limpiar() { rm -rf "${parcial:?}"; }
preparar
mkdir "$parcial"
for c in "${componentes[@]}"; do
  huellas "${ORIGEN[$c]}" >"$TRABAJO/$c.sha256"
  echo "componente $c $(wc -l <"$TRABAJO/$c.sha256" | tr -d ' ')" >>"$TRABAJO/manifiesto"
  sed "s|^|$c |" "$TRABAJO/$c.sha256" >>"$TRABAJO/manifiesto"
  tar -C "${ORIGEN[$c]}" -cf - . | cifrar "$parcial/$c.tar.gpg"
done
cifrar "$parcial/manifiesto.gpg" <"$TRABAJO/manifiesto"
mv "$parcial" "$PJL_RESPALDO_DESTINO/$nombre"
echo "Copia creada: $PJL_RESPALDO_DESTINO/$nombre"
grep '^componente ' "$TRABAJO/manifiesto"

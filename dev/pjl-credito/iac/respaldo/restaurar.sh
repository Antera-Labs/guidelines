#!/usr/bin/env bash
# Restaura una copia de respaldar.sh en una carpeta vacía y comprueba el número de archivos y la huella de cada uno.
# Si algo falla (clave equivocada, archivo alterado o ausente), no deja nada restaurado.
# Requiere PJL_RESPALDO_CLAVE_ARCHIVO, PJL_RPO_HORAS y PJL_RTO_HORAS. Oracle: después, oracle.sh restaurar.
# Uso: restaurar.sh <carpeta-de-la-copia> <carpeta-destino-vacía>
set -euo pipefail
# shellcheck source=comun.sh
source "$(dirname "$0")/comun.sh"

[[ $# -eq 2 && -n $1 && -n $2 ]] || error "uso: restaurar.sh <copia> <destino-vacío>"
copia=$1 destino=$2
objetivos
clave
[[ -f $copia/manifiesto.gpg ]] || error "$copia no es una copia (falta manifiesto.gpg)"
[[ ! -e $destino || -z $(ls -A "$destino") ]] || error "$destino no está vacía"
mkdir -p "$destino"

completo=no
inicio=$SECONDS
limpiar() {
  [[ $completo == si ]] || rm -rf "${destino:?}/expediente" "${destino:?}/keystore" "${destino:?}/oracle"
}
preparar
descifrar "$copia/manifiesto.gpg" "$TRABAJO/manifiesto"
componentes=$(awk '$1 == "componente" { print $2 }' "$TRABAJO/manifiesto")
[[ -n $componentes ]] || error "el manifiesto no declara ningún componente"
for c in $componentes; do
  [[ $c == expediente || $c == keystore || $c == oracle ]] || error "componente desconocido en el manifiesto: $c"
  [[ -f $copia/$c.tar.gpg ]] || error "falta $c.tar.gpg"
  descifrar "$copia/$c.tar.gpg" "$TRABAJO/$c.tar"
  mkdir "$destino/$c"
  tar -C "$destino/$c" -xf "$TRABAJO/$c.tar"
  rm -f "${TRABAJO:?}/${c:?}.tar"
  awk -v c="$c" '$1 == c' "$TRABAJO/manifiesto" | sed "s|^$c ||" >"$TRABAJO/esperado"
  huellas "$destino/$c" >"$TRABAJO/obtenido"
  diff "$TRABAJO/esperado" "$TRABAJO/obtenido" >/dev/null ||
    error "«$c» no coincide: cambia el número de archivos o alguna huella"
  echo "Restaurado y comprobado: $c ($(wc -l <"$TRABAJO/obtenido" | tr -d ' ') archivos)"
done
completo=si
segundos=$((SECONDS - inicio))
echo "Archivos restaurados en $segundos s (objetivo de recuperación: $PJL_RTO_HORAS h; falta sumar lo que tarde Oracle)"
((segundos <= PJL_RTO_HORAS * 3600)) || error "la restauración superó el RTO"

#!/usr/bin/env bash
# Respaldo cifrado y restauración (iac/respaldo) con un juego pequeño de archivos y con Oracle sustituido por guiones:
# no prueba expdp ni impdp reales. Requiere bash, gpg, tar y sha256sum.   bash tests/iac/respaldo_test.sh
set -uo pipefail
R=$(cd "$(dirname "$0")/../../iac/respaldo" && pwd)
T=$(mktemp -d)
trap 'rm -rf "${T:?}"' EXIT
FALLAS=0
ok() { echo "[OK ] $1"; }
falla() { echo "[FALLA] $1"; FALLAS=$((FALLAS + 1)); }
pasa() { local n=$1; shift; if "$@" >"$T/salida" 2>&1; then ok "$n"; else falla "$n"; tail -5 "$T/salida"; fi; }
# El rechazo debe venir del guion (mensaje «respaldo: …») y no de que el guion falte o se rompa
rechaza() {
  local n=$1; shift
  if "$@" >"$T/salida" 2>&1; then falla "$n"; tail -5 "$T/salida"
  elif grep -q '^respaldo: ' "$T/salida"; then ok "$n"
  else falla "$n (falló por otra causa)"; tail -5 "$T/salida"; fi
}
ausente() { local n=$1; if [ -e "$2" ]; then falla "$n"; else ok "$n"; fi; }

mkdir -p "$T/expediente/12/a b" "$T/keystore/tde" "$T/volcado/x" "$T/copias"
printf 'contrato de prueba\n' >"$T/expediente/12/a b/contrato ñ.pdf"
head -c 200000 /dev/urandom >"$T/expediente/12/foto.jpg"
head -c 4000 /dev/urandom >"$T/keystore/tde/ewallet.p12"
head -c 4000 /dev/urandom >"$T/volcado/x/volcado.dmp"
head -c 48 /dev/urandom | base64 >"$T/clave"
head -c 48 /dev/urandom | base64 >"$T/otra-clave"
echo corta >"$T/clave-corta"

export PJL_RESPALDO_DESTINO="$T/copias" PJL_RESPALDO_CLAVE_ARCHIVO="$T/clave" PJL_RPO_HORAS=24 PJL_RTO_HORAS=4
export PJL_RESPALDO_COMPONENTES="expediente oracle" PJL_EXPEDIENTE_DIR="$T/expediente" PJL_KEYSTORE_DIR="$T/keystore" PJL_ORACLE_VOLCADO_DIR="$T/volcado"

for v in PJL_RPO_HORAS PJL_RTO_HORAS PJL_RESPALDO_CLAVE_ARCHIVO PJL_RESPALDO_DESTINO PJL_RESPALDO_COMPONENTES; do
  rechaza "sin $v no respalda" env -u "$v" bash "$R/respaldar.sh"
done
rechaza "una clave corta se rechaza" env PJL_RESPALDO_CLAVE_ARCHIVO="$T/clave-corta" bash "$R/respaldar.sh"
cp "$T/clave" "$T/volcado/clave"
rechaza "la clave no puede ir dentro de lo respaldado" env PJL_RESPALDO_CLAVE_ARCHIVO="$T/volcado/clave" bash "$R/respaldar.sh"
rm -f "${T:?}/volcado/clave"
rechaza "comprobar el RPO sin ninguna copia falla" bash "$R/respaldar.sh" --comprobar-rpo

pasa "respalda" bash "$R/respaldar.sh"
copia=$(find "$T/copias" -mindepth 1 -maxdepth 1 -type d -name 'pjl-*' | head -1)
pasa "comprobar el RPO con una copia reciente" bash "$R/respaldar.sh" --comprobar-rpo
if [ -n "$copia" ] && ! grep -rq 'contrato de prueba' "$copia"; then ok "la copia no contiene texto en claro"; else falla "la copia no contiene texto en claro"; fi
pasa "restaura" bash "$R/restaurar.sh" "$copia" "$T/restaurado"
pasa "el expediente restaurado es idéntico" diff -r "$T/expediente" "$T/restaurado/expediente"
pasa "el volcado restaurado es idéntico" diff -r "$T/volcado" "$T/restaurado/oracle"
rechaza "el keystore no se mezcla con los datos" env PJL_RESPALDO_COMPONENTES="oracle keystore" bash "$R/respaldar.sh"
mkdir "$T/copias-keystore"
pasa "el keystore se respalda aparte" env PJL_RESPALDO_COMPONENTES=keystore PJL_RESPALDO_DESTINO="$T/copias-keystore" PJL_RESPALDO_CLAVE_ARCHIVO="$T/otra-clave" bash "$R/respaldar.sh"
pasa "y se restaura" env PJL_RESPALDO_CLAVE_ARCHIVO="$T/otra-clave" bash "$R/restaurar.sh" "$(find "$T/copias-keystore" -mindepth 1 -maxdepth 1 -name 'pjl-*')" "$T/llaves"
pasa "el keystore restaurado es idéntico" diff -r "$T/keystore" "$T/llaves/keystore"
# El expediente en uso: entra un archivo nuevo mientras se copia (el cifrado arranca con la copia a medias)
mkdir "$T/copias-vivo" "$T/vivo"
printf '#!/usr/bin/env bash\ncase " $* " in *" --symmetric "*) echo nuevo >"%s/vivo/nuevo-$$" ;; esac\nexec %s "$@"\n' "$T" "$(command -v gpg)" >"$T/vivo-gpg"
mkdir "$T/bin-vivo" && mv "$T/vivo-gpg" "$T/bin-vivo/gpg" && chmod +x "$T/bin-vivo/gpg"
for n in 1 2 3; do head -c 300000 /dev/urandom >"$T/vivo/doc$n"; done
pasa "respalda con el expediente en uso" env PATH="$T/bin-vivo:$PATH" PJL_RESPALDO_COMPONENTES=expediente PJL_EXPEDIENTE_DIR="$T/vivo" PJL_RESPALDO_DESTINO="$T/copias-vivo" bash "$R/respaldar.sh"
pasa "y esa copia se restaura" bash "$R/restaurar.sh" "$(find "$T/copias-vivo" -mindepth 1 -maxdepth 1 -name 'pjl-*')" "$T/vivo-restaurado"
rechaza "no restaura sobre una carpeta con contenido" bash "$R/restaurar.sh" "$copia" "$T/restaurado"
rechaza "con la clave equivocada falla" env PJL_RESPALDO_CLAVE_ARCHIVO="$T/otra-clave" bash "$R/restaurar.sh" "$copia" "$T/mal1"
ausente "y no deja nada restaurado" "$T/mal1/expediente"

cp -R "$copia" "$T/alterada"
f="$T/alterada/oracle.tar.gpg"
printf 'XXXX' | dd of="$f" bs=1 seek=$(($(wc -c <"$f") / 2)) conv=notrunc 2>/dev/null
rechaza "un archivo alterado falla" bash "$R/restaurar.sh" "$T/alterada" "$T/mal2"
ausente "y tampoco deja lo que ya había restaurado" "$T/mal2/expediente"
cp -R "$copia" "$T/falsa"
printf 'componente expediente 0\n' | gpg --batch --quiet --store >"$T/falsa/manifiesto.gpg" 2>/dev/null
rechaza "un manifiesto sin cifrar, puesto por un tercero, se rechaza" bash "$R/restaurar.sh" "$T/falsa" "$T/mal3"
cp -R "$copia" "$T/incompleta" && rm -f "${T:?}/incompleta/oracle.tar.gpg"
rechaza "una copia incompleta falla" bash "$R/restaurar.sh" "$T/incompleta" "$T/mal4"

# Oracle: expdp, impdp y sqlplus sustituidos; se comprueba la orquestación y la comparación de conteos
mkdir -p "$T/bin" "$T/volcados"
cat >"$T/bin/sqlplus" <<'S'
#!/usr/bin/env bash
sql=$(cat)
case $sql in
  *TIMESTAMP_TO_SCN*) echo 'SCN|12345' ;;
  *) echo 'CONTEO|TB_SOCIO|10'; echo "CONTEO|TB_AUDITORIA|${CONTEO_AUDITORIA:-25}"; echo 'OBJETOS|TABLE|VALID|2' ;;
esac
S
cat >"$T/bin/expdp" <<'S'
#!/usr/bin/env bash
echo "$@" >>"$PRUEBA_ARGS"
for a in "$@"; do case $a in dumpfile=*) d=${a#dumpfile=} ;; esac; done
echo 'volcado de prueba' >"$PJL_ORACLE_VOLCADO_DIR/${d}"
S
cat >"$T/bin/impdp" <<'S'
#!/usr/bin/env bash
echo "$@" >>"$PRUEBA_ARGS"
S
chmod +x "$T"/bin/*
export PATH="$T/bin:$PATH" PRUEBA_ARGS="$T/args" PJL_ORACLE_ALIAS=pjl_respaldo PJL_ORACLE_DIRECTORIO=PJL_RESPALDO PJL_ORACLE_VOLCADO_DIR="$T/volcados"
mkdir "$T/copias-oracle"
export PJL_RESPALDO_DESTINO="$T/copias-oracle"
pasa "respalda Oracle con sus conteos" bash "$R/oracle.sh" respaldar
copia=$(find "$T/copias-oracle" -mindepth 1 -maxdepth 1 -type d -name 'pjl-*' | head -1)
if [ -z "$(ls -A "$T/volcados")" ]; then ok "no queda ningún volcado en claro"; else falla "no queda ningún volcado en claro"; fi
pasa "restaura la copia de Oracle" bash "$R/restaurar.sh" "$copia" "$T/ora"
pasa "importa y los conteos coinciden" bash "$R/oracle.sh" restaurar "$T/ora/oracle"
rechaza "si un conteo difiere, falla" env CONTEO_AUDITORIA=24 bash "$R/oracle.sh" restaurar "$T/ora/oracle"
if [ -s "$T/args" ] && ! grep -Eq 'userid=[^ ]*[A-Za-z0-9_]/' "$T/args"; then ok "la contraseña no viaja en los argumentos"; else falla "la contraseña no viaja en los argumentos"; fi

echo
if [ "$FALLAS" -eq 0 ]; then echo Correcto; else echo "$FALLAS comprobaciones fallidas"; fi
exit "$((FALLAS > 0))"

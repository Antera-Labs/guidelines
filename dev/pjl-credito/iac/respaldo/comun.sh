# shellcheck shell=bash
# Lo común de respaldar.sh, restaurar.sh y oracle.sh (se carga con «source»).
# RTO y RPO los aprueba la cooperativa: son obligatorios y no tienen valor por defecto.
error() { echo "respaldo: $1" >&2; exit 1; }

requiere() {
  local v
  for v in "$@"; do [[ -n "${!v:-}" ]] || error "falta $v"; done
}

objetivos() {
  requiere PJL_RPO_HORAS PJL_RTO_HORAS
  [[ $PJL_RPO_HORAS =~ ^[1-9][0-9]*$ && $PJL_RTO_HORAS =~ ^[1-9][0-9]*$ ]] || error "PJL_RPO_HORAS y PJL_RTO_HORAS son horas enteras"
}

# La clave se lee de un archivo: nunca llega como argumento ni como variable con su valor
clave() {
  requiere PJL_RESPALDO_CLAVE_ARCHIVO
  [[ -r $PJL_RESPALDO_CLAVE_ARCHIVO ]] || error "no se puede leer PJL_RESPALDO_CLAVE_ARCHIVO"
  local primera=""
  IFS= read -r primera <"$PJL_RESPALDO_CLAVE_ARCHIVO" || true
  ((${#primera} >= 32)) || error "la clave necesita 32 caracteres o más en su primera línea (openssl rand -base64 48)"
  CLAVE_GPG=$primera
}

# gpg usa una carpeta propia y temporal: funciona con el sistema de archivos de solo lectura y no toca la del usuario
preparar() {
  umask 077
  TRABAJO=$(mktemp -d)
  mkdir "$TRABAJO/gnupg"
  export GNUPGHOME=$TRABAJO/gnupg
  trap 'gpgconf --kill all >/dev/null 2>&1; rm -rf "${TRABAJO:?}"; limpiar' EXIT
}
limpiar() { :; }

gpg_pjl() { gpg --batch --no-tty --quiet --pinentry-mode loopback --passphrase-fd 3 "$@" 3<<<"$CLAVE_GPG"; }
cifrar() { gpg_pjl --symmetric --cipher-algo AES256 --output "$1"; }
# Solo vale lo que venía cifrado con esta clave y sin cambios: gpg también «descifra» sin error un mensaje sin cifrar
descifrar() {
  gpg_pjl --status-file "$TRABAJO/estado" --output "$2" --decrypt "$1" ||
    error "no se pudo descifrar $1 (clave equivocada o archivo alterado)"
  local marca
  for marca in DECRYPTION_OKAY GOODMDC; do
    grep -q "^\[GNUPG:\] $marca" "$TRABAJO/estado" || error "$1 no está cifrado y autenticado con esta clave"
  done
}

huellas() { (cd "$1" && find . -type f -print0 | LC_ALL=C sort -z | xargs -0 -r sha256sum); }

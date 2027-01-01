#!/bin/sh
# Genera la configuración de Alertmanager con el destinatario de las variables PJL_ALERTAS_*, la valida con amtool y
# arranca. El repositorio no trae ningún destinatario: fuera de desarrollo y UAT, sin él no arranca.
#   PJL_ALERTAS_CORREO            destinatarios separados por coma (con PJL_ALERTAS_SMTP y PJL_ALERTAS_REMITENTE)
#   PJL_ALERTAS_WEBHOOK_ARCHIVO   alternativa o complemento: archivo (secreto) con la URL que recibe el aviso
#   PJL_ALERTAS_SMTP              servidor:puerto
#   PJL_ALERTAS_REMITENTE         dirección que envía
#   PJL_ALERTAS_SMTP_USUARIO y PJL_ALERTAS_SMTP_CLAVE_ARCHIVO   si el servidor pide autenticación
#   PJL_ALERTAS_SMTP_TLS          true (por defecto) o false
#   PJL_ALERTAS_SOLO_VALIDAR=si   genera, valida y termina
set -eu

error() { echo "alertmanager: $1" >&2; exit 1; }
# Una sola línea y solo los caracteres esperados: el valor se escribe dentro del YAML
valida() {
  if [ "$(printf '%s' "$2" | wc -l)" -ne 0 ] || ! printf '%s' "$2" | grep -Eq "^($3)\$"; then
    error "$1 no tiene un valor válido"
  fi
}

entorno=${PJL_ENTORNO:-produccion}
correo=${PJL_ALERTAS_CORREO:-}
webhook=${PJL_ALERTAS_WEBHOOK_ARCHIVO:-}
salida=${PJL_ALERTAS_CONFIG:-/tmp/alertmanager.yml}

if [ -z "$correo" ] && [ -z "$webhook" ]; then
  case $entorno in
    desarrollo|uat|uat-local) echo "alertmanager: sin destinatario; las alertas solo se ven en la consola ($entorno)" >&2 ;;
    *) error "falta el destinatario de las alertas (PJL_ALERTAS_CORREO o PJL_ALERTAS_WEBHOOK_ARCHIVO)" ;;
  esac
fi

umask 077
{
  if [ -n "$correo" ]; then
    direccion='[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+'
    valida PJL_ALERTAS_CORREO "$correo" "$direccion(,$direccion)*"
    valida PJL_ALERTAS_REMITENTE "${PJL_ALERTAS_REMITENTE:-}" "$direccion"
    valida PJL_ALERTAS_SMTP "${PJL_ALERTAS_SMTP:-}" '[A-Za-z0-9.-]+:[0-9]+'
    tls=${PJL_ALERTAS_SMTP_TLS:-true}
    valida PJL_ALERTAS_SMTP_TLS "$tls" 'true|false'
    case $tls:$entorno in
      true:*|false:desarrollo|false:uat|false:uat-local) ;;
      *) error "PJL_ALERTAS_SMTP_TLS=false solo se admite en desarrollo y UAT" ;;
    esac
    printf "global:\n  smtp_smarthost: '%s'\n  smtp_from: '%s'\n  smtp_require_tls: %s\n" \
      "$PJL_ALERTAS_SMTP" "$PJL_ALERTAS_REMITENTE" "$tls"
    if [ -n "${PJL_ALERTAS_SMTP_USUARIO:-}" ]; then
      valida PJL_ALERTAS_SMTP_USUARIO "$PJL_ALERTAS_SMTP_USUARIO" '[A-Za-z0-9._%+@-]+'
      [ -r "${PJL_ALERTAS_SMTP_CLAVE_ARCHIVO:-}" ] || error "PJL_ALERTAS_SMTP_CLAVE_ARCHIVO no se puede leer"
      valida PJL_ALERTAS_SMTP_CLAVE_ARCHIVO "$PJL_ALERTAS_SMTP_CLAVE_ARCHIVO" '[A-Za-z0-9._/-]+'
      printf "  smtp_auth_username: '%s'\n  smtp_auth_password_file: '%s'\n" \
        "$PJL_ALERTAS_SMTP_USUARIO" "$PJL_ALERTAS_SMTP_CLAVE_ARCHIVO"
    fi
  fi
  printf 'route:\n  receiver: guardia\n  group_by: [alertname]\n  group_wait: 30s\n  group_interval: 5m\n  repeat_interval: 4h\n'
  printf 'receivers:\n  - name: guardia\n'
  if [ -n "$correo" ]; then
    printf "    email_configs:\n      - to: '%s'\n        send_resolved: true\n" "$correo"
  fi
  if [ -n "$webhook" ]; then
    valida PJL_ALERTAS_WEBHOOK_ARCHIVO "$webhook" '[A-Za-z0-9._/-]+'
    [ -r "$webhook" ] || error "PJL_ALERTAS_WEBHOOK_ARCHIVO no se puede leer"
    printf "    webhook_configs:\n      - url_file: '%s'\n        send_resolved: true\n" "$webhook"
  fi
} > "$salida"

amtool check-config "$salida"
[ "${PJL_ALERTAS_SOLO_VALIDAR:-}" = si ] && exit 0
exec alertmanager --config.file="$salida" --storage.path=/alertmanager

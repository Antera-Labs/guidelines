#!/usr/bin/env bash
# JDBC sobre TLS (SAD §9, Tabla 9.2: 1521/2484). Comprueba que core-api se conecta a Oracle por TCPS cambiando solo la
# configuración: PJL_DB_URL y el almacén de confianza de la JVM. Crea su propia red, su Oracle y un certificado de
# prueba, y los elimina al terminar; no toca ninguna otra base. No acredita el certificado ni la base institucionales.
#   bash tests/database/jdbc_tls_test.sh <imagen-oracle> <imagen-core-api>
set -euo pipefail
export MSYS_NO_PATHCONV=1
ORACLE_IMG="$1" API_IMG="$2"
N="pjl-jdbc-tls-$$" JDK="${JDK_IMAGEN:-eclipse-temurin:21-jdk}"
PKI="https://repo1.maven.org/maven2/com/oracle/database/security/oraclepki/23.26.4.0.0/oraclepki-23.26.4.0.0.jar"
CLAVE="$(head -c 18 /dev/urandom | base64 | tr -d '+/=')Aa1" FALLAS=0
limpiar() { docker rm -f -v "$N-api" "$N-sin" "$N-ora" >/dev/null 2>&1 || true; docker volume rm "$N" >/dev/null 2>&1 || true; docker network rm "$N" >/dev/null 2>&1 || true; }
trap limpiar EXIT
ok() { if [ "$2" = "$3" ]; then echo "[OK] $1"; else echo "[FALLA] $1 (esperado «$2», obtenido «$3»)"; FALLAS=$((FALLAS + 1)); fi; }
# Conexiones establecidas desde un contenedor hacia un puerto remoto (en hexadecimal) según el propio núcleo
conexiones() { docker exec "$1" cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | awk -v p=":$2" '$3 ~ p"$" && $4 == "01"' | wc -l | tr -d ' '; }
espera_api() { for _ in $(seq 1 60); do grep -q '"UP"' <<<"$(docker exec "$1" wget -qO- http://127.0.0.1:8080/actuator/health 2>/dev/null)" && { echo UP; return; }; sleep 3; done; echo SIN_RESPUESTA; }
registra() { grep -qi "$2" <<<"$(docker logs "$1" 2>&1)"; }

docker network create "$N" >/dev/null && docker volume create "$N" >/dev/null
# Certificado de servidor (wallet de Oracle) y almacén de confianza con solo su parte pública
docker run --rm -i -v "$N:/w" -e CLAVE="$CLAVE" -e CN="$N-ora" "$JDK" bash -s <<E1
set -e
cd /w && mkdir -p servidor cliente
curl -fsS -o /tmp/pki.jar "$PKI"
pki() { java -cp /tmp/pki.jar oracle.security.pki.textui.OraclePKITextUI "\$@" >/tmp/pki.log 2>&1 || { cat /tmp/pki.log; exit 1; }; }
pki wallet create -wallet servidor -pwd "\$CLAVE" -auto_login
pki wallet add -wallet servidor -pwd "\$CLAVE" -dn "CN=\$CN" -keysize 2048 -self_signed -validity 2 -sign_alg sha256
pki wallet export -wallet servidor -pwd "\$CLAVE" -dn "CN=\$CN" -cert /tmp/ca.pem
keytool -importcert -noprompt -alias oracle -file /tmp/ca.pem -keystore cliente/confianza.p12 -storetype PKCS12 -storepass "\$CLAVE" 2>/dev/null
chown -R 54321:54321 servidor && chmod -R a+rX cliente && chmod 700 servidor
E1
docker run -d --name "$N-ora" --network "$N" -v "$N:/w:ro" -e ORACLE_PASSWORD="$CLAVE" -e APP_USER=SCORE_PJL -e APP_USER_PASSWORD="$CLAVE" -e PJL_DATOS_PRUEBA=si "$ORACLE_IMG" >/dev/null
for _ in $(seq 1 100); do registra "$N-ora" 'DATABASE IS READY TO USE' && break; sleep 4; done
docker exec -i "$N-ora" bash -s <<'E2'
set -e
cd "$ORACLE_HOME/network/admin"
sed -i 's/^\( *\)(ADDRESS = (PROTOCOL = TCP)(HOST=[^)]*)(PORT = 1521))/&\n\1(ADDRESS = (PROTOCOL = TCPS)(HOST = 0.0.0.0)(PORT = 2484))/' listener.ora
printf '%s\n' 'SSL_CLIENT_AUTHENTICATION = FALSE' 'SSL_VERSION = 1.2 or 1.3' 'WALLET_LOCATION = (SOURCE = (METHOD = FILE)(METHOD_DATA = (DIRECTORY = /w/servidor)))' | tee -a listener.ora >>sqlnet.ora
lsnrctl stop >/dev/null && lsnrctl start >/dev/null
echo 'alter system register;' | sqlplus -s / as sysdba >/dev/null
E2
sleep 5
ok "El listener de Oracle atiende TCPS en 2484" 1 "$(docker exec "$N-ora" lsnrctl status | grep -ci 'PROTOCOL=tcps' || true)"
api() { docker run -d --name "$1" --network "$N" -v "$N:/w:ro" -e SPRING_PROFILES_ACTIVE=simulador -e PJL_DB_USER=SCORE_PJL -e PJL_DB_PASSWORD="$CLAVE" \
  -e PJL_DB_URL="jdbc:oracle:thin:@tcps://$N-ora:2484/FREEPDB1?ssl_server_dn_match=true" -e JAVA_TOOL_OPTIONS="$2" "$API_IMG" >/dev/null; }
api "$N-api" "-Djavax.net.ssl.trustStore=/w/cliente/confianza.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=$CLAVE"
ok "core-api arranca con su base por TCPS" UP "$(espera_api "$N-api")"
ok "Todas sus conexiones van a 2484 y ninguna a 1521" "si 0" "$([ "$(conexiones "$N-api" 09B4)" -gt 0 ] && echo si || echo no) $(conexiones "$N-api" 05F1)"
docker rm -f "$N-api" >/dev/null
api "$N-sin" "-Dpjl.sin=confianza"
for _ in $(seq 1 40); do registra "$N-sin" 'unable to find valid certification path\|PKIX path' && break; sleep 3; done
ok "Sin el certificado de confianza, la conexión se rechaza" si "$(registra "$N-sin" 'unable to find valid certification path\|PKIX path' && echo si || echo no)"
echo; echo "$((4 - FALLAS))/4 comprobaciones correctas"; [ "$FALLAS" -eq 0 ]

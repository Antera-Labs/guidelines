# ---- Oracle 23 Free con el esquema SCORE_PJL (SAD v2.1.0 §10.1) para desarrollo, UAT y el clúster de pruebas.
# Al primer arranque, gvenzl/oracle-free crea SCORE_PJL (APP_USER / APP_USER_PASSWORD) y ejecuta
# init/10_cargar_esquema.sql, que carga 01 → 04 y, solo con PJL_DATOS_PRUEBA=si, los datos de prueba (05). Las claves llegan por variables de entorno (Secret), nunca en la imagen.
# [Objetivo] Producción usa la base institucional (TDE, RMAN): esta imagen no se despliega allí.
FROM gvenzl/oracle-free:23-slim-faststart@sha256:cebd977833411a42170777d8e9ccf616a028a2bb137ae96498354ab6c7510268
# Parches del sistema operativo (Oracle Linux 8) publicados después de la imagen base: el criterio del release es
# CRITICAL/HIGH con corrección = 0 sin exclusiones (Trivy). Solo actualiza paquetes ya instalados.
USER root
RUN microdnf -y update --nodocs && microdnf clean all && rm -rf /var/cache/yum /var/cache/dnf
USER oracle
COPY --chown=oracle:oinstall 01_esquema.sql 02_catalogos.sql 03_pkg_credito.sql 04_vistas.sql 05_datos_prueba.sql 06_primer_admin.sql 07_*.sql 08_*.sql /opt/pjl/sql/
COPY --chown=oracle:oinstall migraciones/ /opt/pjl/sql/migraciones/
COPY --chown=oracle:oinstall init/10_cargar_esquema.sql /container-entrypoint-initdb.d/
EXPOSE 1521

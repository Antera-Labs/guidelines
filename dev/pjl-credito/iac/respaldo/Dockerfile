# Imagen del CronJob de respaldo (k8s/overlays/respaldo): bash, gpg y coreutils. Se construye y publica en el registro
# de la cooperativa:   docker build -t <registro>/pjl-credito-respaldo:<versión> iac/respaldo
FROM alpine:3.22
RUN apk add --no-cache bash coreutils findutils gnupg tar
COPY comun.sh respaldar.sh restaurar.sh /opt/pjl/respaldo/
USER 10001

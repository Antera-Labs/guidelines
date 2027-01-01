# Imagen del CronJob de respaldo (k8s/overlays/respaldo): bash, gpg y coreutils. Se construye y publica en el registro
# de la cooperativa:   docker build -t <registro>/pjl-credito-respaldo:<versión> iac/respaldo
FROM alpine:3.22@sha256:49340b346798875b5592e5d420241f2f9cfba5f47e62ebb1446a1b34734e898f
RUN apk add --no-cache bash coreutils findutils gnupg tar
COPY comun.sh respaldar.sh restaurar.sh /opt/pjl/respaldo/
USER 10001

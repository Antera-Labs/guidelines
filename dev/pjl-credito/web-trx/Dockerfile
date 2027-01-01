# ---- compilación (Node 22)
FROM node:22-alpine@sha256:83d923b3c7447fd998cbada9d918d67f64efc7375a104f4ce681f0e8cd496400 AS compilacion
WORKDIR /app
COPY package*.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY . .
RUN npm run build -- --configuration production

# ---- ejecución: NGINX sin privilegios (uid 101, puerto 8080), SAD §9.4 y §12.1
FROM nginxinc/nginx-unprivileged:1.31-alpine@sha256:b5047b9b76845eac124358373c6852377c52e4b05834a47647e955dd91cb8f1e
# Parches de Alpine publicados después de la imagen base (el release la escanea con Trivy).
USER root
RUN apk upgrade --no-cache
COPY --from=compilacion /app/dist/web/browser /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
USER 101
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s CMD wget -qO- http://127.0.0.1:8080/healthz >/dev/null 2>&1 || exit 1

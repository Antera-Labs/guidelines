# nginx/ — Reverse Proxy del prototipo (SAD v2.1.0, Tabla 8.1b · capa 3 Plataforma / 4 Infraestructura)

| Archivo | Uso |
|---|---|
| `gateway.conf` | Gateway HTTP de desarrollo (`docker compose up`, puerto 8088). Enruta por host: `trx.localhost` → web-trx, `socio.localhost` → app-socio y `/api/*` → core-api. |
| `gateway-tls.conf` | Misma topología con **TLS 1.3** únicamente (`ssl_protocols TLSv1.3`) y HSTS. Perfil `tls` de Compose (puerto 8443). |
| `seguridad.conf` | Cabeceras comunes: CSP, `nosniff`, `X-Frame-Options`, `Referrer-Policy`, `Permissions-Policy`. |
| `certs/` | Certificados locales (no se versionan; `.gitignore`). |

En Kubernetes el mismo papel lo cumple el Ingress `pjl-ingress` (`k8s/ingress.yaml`) con el NGINX Ingress Controller,
que inyecta la CSP y fuerza TLS 1.3 mediante anotaciones.

Generar un certificado autofirmado **solo para desarrollo** (no lo uses en UAT/producción):

```bash
openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=pjl-credito.local" \
  -addext "subjectAltName=DNS:trx.localhost,DNS:socio.localhost,DNS:trx.pjl-credito.local,DNS:socio.pjl-credito.local" \
  -keyout nginx/certs/tls.key -out nginx/certs/tls.crt
docker compose --profile tls up -d gateway-tls
```

**[Objetivo]** WAF con reglas OWASP en el perímetro IaaS (SAD §8.4, §12.2): no forma parte del prototipo.

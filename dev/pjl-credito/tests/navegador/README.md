# Pruebas en navegador real (Playwright · Chromium)

`navegador_sad.py` abre web-trx (Angular) y app-socio (React PWA) en Chromium sin interfaz y comprueba lo que el
usuario ve y lo que el navegador envía. No sustituye a las pruebas de API: verifica la frontera de presentación.

Qué comprueba:

- **web-trx:** guardas RBAC (ruta protegida → `/ingreso`; ASESOR sin `/provisiones` ni `/comite`), el JWT en
  `Authorization: Bearer` de cada llamada a `/api`, la bandeja con filas reales, y el expediente con PD interna 60 %,
  PD del buró 40 %, PD maestra 60/40, categoría y factores. También que CARTERA vea la pérdida esperada, que no haya
  violaciones de CSP y que no haya errores JS.
- **app-socio** (viewport móvil 390×844): inicio de sesión, saludo con el nombre del socio, manifiesto y service
  worker de la PWA, acceso a sus solicitudes, `403` en rutas del personal (`/cartera`) y consola sin errores.

## Ejecutar contra el despliegue en kind

Desde `dev/pjl-credito`, con el clúster de `deployments/kind-local/` levantado. Se usa la imagen oficial, que ya
trae los navegadores:

```bash
NODO=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' pjl-v210-verif-control-plane)
docker run --rm --network kind \
  --add-host trx.pjl-credito.coop:$NODO --add-host socio.pjl-credito.coop:$NODO \
  -v "$PWD/tests:/pruebas:ro" mcr.microsoft.com/playwright/python:v1.66.0-noble \
  sh -c "pip install -q playwright==1.66.0 && python -I /pruebas/navegador/navegador_sad.py \
         --trx https://trx.pjl-credito.coop --socio https://socio.pjl-credito.coop --inseguro"
```

`--inseguro` solo acepta el certificado autofirmado del entorno de prueba. Contra Docker Compose sirve igual, con
`--trx http://localhost:8081 --socio http://localhost:8082` y `--network host`.

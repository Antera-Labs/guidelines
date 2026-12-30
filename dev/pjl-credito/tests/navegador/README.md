# Pruebas en navegador real (Playwright · Chromium)

Hay dos pruebas: el **crédito completo con varias cuentas** (`credito_completo.py`) y las **pantallas por rol**
(`navegador_sad.py`). No sustituyen a las pruebas de API: verifican lo que cada usuario ve.

## Crédito completo con varias cuentas

El socio usa la app en tamaño de teléfono y el personal la web, todos conectados a la vez: cada cuenta en su ventana, sin
cerrar sesión para cambiar de rol. Después de cada paso del personal se comprueba lo que ve el socio.

```bash
make test-navegador                                  # los 15 flujos, uno a uno y con ventanas visibles
make test-navegador-happy                            # solo A y B, con ventanas visibles
make test-navegador VISUAL=no                        # sin ventanas y hasta tres a la vez: más rápido
./tests/navegador/correr.sh --flujo comite --visual  # un flujo con ventanas visibles
./tests/navegador/correr.sh --flujo 3,11 --conservar # deja la pila para investigar; --eliminar la quita
```

Con ventanas, cada acción tarda 1 segundo y cada pantalla terminada queda 3 segundos a la vista con un rótulo (flujo, cuenta y
paso). Se cambia con `--lento <milisegundos>` y `--pausa <segundos>`. No cierres las ventanas durante la prueba.

En PowerShell: `.\tests\navegador\correr.ps1 -Flujo comite -Visual`. Hacen falta Docker, Python 3.10 o posterior y Git; la
primera vez se instalan Playwright y Chromium en `tests/navegador/.venv`.

| Flujo | Qué prueba |
|---|---|
| A | Aprobación automática, de la solicitud en la app al pagaré legalizado |
| B | Aprobación por el comité, con acta y votos |
| 1 | Cinco códigos dactilares errados y desbloqueo del Jefe de Agencia |
| 2 | Registro Civil sin código dactilar: 502, sin gastar intentos |
| 3 | Coincidencia PLA/FT: Cumplimiento la ve; al socio no se le revela |
| 4 | Sin autorización LOPDP no se registra la solicitud (web y app) |
| 5 | Rechazo por mora propia |
| 6 | Socio sin historial en el buró: va a verificación, sin score inventado |
| 7 | Contraoferta del Nanocrédito, que el socio acepta |
| 8 | El comité rechaza; sin acta no hay fallo |
| 9 | El socio rechaza la oferta y ya no se puede desembolsar |
| 10 | Un asesor no puede fallar por el comité |
| 11 | Bloqueo por tres claves erradas y desbloqueo con el enlace del correo |
| 12 | scoring-ml caído: decide el modelo de respaldo GLM |
| 13 | Cobranza: visita con promesa de pago |

- **Pila desechable:** `compose.navegador.yml` levanta el proyecto `pjl-navegador` con base, puertos (18080 a 18090) y subred
  propios, y se elimina al terminar. No toca la pila de desarrollo `pjl-credito`.
- **Registro Civil:** `registro_civil_prueba.py` es un intermediario que solo quita el código dactilar a la cédula del flujo 2.
- **Cuentas:** cada flujo usa su propio socio sintético y corren hasta tres a la vez; 7 y 12 van solos porque cambian el
  estado común. La clave de demostración se lee de `GET /api/v1/auth/demo` al arrancar y no queda en las evidencias.
- **Evidencias:** `resultados/<flujo>/` (fuera de Git) guarda capturas por paso, un video por cuenta y trazas. Las trazas llevan
  tokens de la pila de prueba: no las compartas. Se abren con `playwright show-trace <archivo.zip>`.
- **Datos sintéticos:** los dictámenes dependen del modelo de respaldo que entrena la imagen de scoring-ml. Si cambia el
  modelo, revisa que cada socio siga llegando al resultado de su flujo; no muevas umbrales.

## Pantallas por rol

`navegador_sad.py` abre web-trx (Angular) y app-socio (React PWA) en Chromium sin interfaz y comprueba lo que el
usuario ve y lo que el navegador envía.

Qué comprueba:

- **web-trx:** guardas RBAC (ruta protegida → `/ingreso`; ASESOR sin `/provisiones` ni `/comite`), el JWT en
  `Authorization: Bearer` de cada llamada a `/api`, la bandeja con filas reales, y el expediente con PD interna 60 %,
  PD del buró 40 %, PD maestra 60/40, categoría y factores. También que CARTERA vea la pérdida esperada, que no haya
  violaciones de CSP y que no haya errores JS.
- **app-socio** (viewport móvil 390×844): inicio de sesión, saludo con el nombre del socio, manifiesto y service
  worker de la PWA, que Chrome la considere instalable, acceso a sus solicitudes, `403` en rutas del personal
  (`/cartera`) y consola sin errores.
- **Solicitud desde la app (US-07)**, en teléfono, tablet y PC: simula la cuota, completa los 4 pasos, comprueba que
  cada aviso de dato faltante se vea en la pantalla y que sin firmar la autorización LOPDP no se envíe nada; al firmar,
  la API responde `201` y el socio ve su solicitud en la etapa 1.

Escribe en la base: crea tres solicitudes del socio de demostración y las desiste al terminar. Úsala solo en entornos
de prueba.

### Ejecutar contra el despliegue en kind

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

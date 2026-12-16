# app-nativa · [Objetivo] App nativa del socio (React Native)

Preparación del canal nativo del SAD v2.1.0 (§6, §12.3). **No es la app en producción:** el prototipo entrega la PWA
`app-socio`. Aquí no se compila ni se publica para Android/iOS (requiere Android SDK/Xcode, firma y tiendas, a cargo de
la cooperativa). Lo que sí se verifica:

| Pieza | Archivo | Verificación |
| :- | :- | :- |
| Contratos compartidos | importa `shared/contracts` (`Operacion`, `Login`, `AlmacenSeguro`, `FijacionCertificados`) | `tsc --noEmit`; una operación del personal (`GET /cartera`) no compila |
| Almacén seguro | `src/nucleo/almacen.ts` + `src/plataforma/llaveroNativo.ts` (react-native-keychain: hardware, solo este dispositivo, biometría o PIN) | caducidad, JWT vencido o corrupto se borra |
| Certificate Pinning | `src/nucleo/fijacion.ts` + `src/plataforma/fijacionNativa.ts` (react-native-ssl-public-key-pinning) | ≥ 2 huellas SPKI SHA-256, dominio, TLS 1.3, caducidad; prueba contra un servidor TLS 1.3 local: clave fijada aceptada, clave ajena rechazada, TLS 1.2 sin negociar |
| Cliente de core-api | `src/nucleo/clienteApi.ts` | HTTPS obligatorio, `X-Correlation-Id` con el formato de core-api, 401 borra la sesión, sin reintentos (pagos) |

```bash
npm install && npm run typecheck && npm test        # Node ≥ 24 y openssl en el PATH
npm run huella -- --host socio.pjl-credito.coop --puerto 18443 --conectar 127.0.0.1 --confiar si \
  --respaldo respaldo.pem --caduca 2027-06-30 > config/fijacion.json                # UAT local (kind)
```

`config/fijacion.json` no se versiona. La plantilla `config/fijacion.ejemplo.json` no trae huellas: con ella la app
arranca **bloqueada**. Las huellas de producción (certificado vigente y clave de respaldo fuera de línea) las entrega
la cooperativa; ver `docs/compliance/17-requisitos-institucionales-pendientes.md`.

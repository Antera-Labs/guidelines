# ADR-002 · App del socio como PWA React, no React Native

- **Estado:** Propuesta (registra lo implementado)
- **Fecha:** 2026-12-07
- **Decisores:** desarrollo frontend y UX
- **SAD:** § 8 capa 1 (App Móvil en React Native, paquetes `.apk` / `.ipa`); § 9 topología móvil

## Contexto

El SAD pide una app nativa para iOS y Android. Publicar en las tiendas exige cuentas de desarrollador, revisión de cada versión y firmar los binarios. El socio solo necesita consultar, solicitar, firmar el consentimiento, subir fotos de documentos y pagar. Todo eso funciona en el navegador del teléfono.

## Decisión

`src/UIs/movil` es una SPA React con Vite y `vite-plugin-pwa`: manifiesto, service worker con `autoUpdate` y se puede instalar en la pantalla de inicio. nginx la sirve en :8082 junto con el proxy a `/api`, igual que la Web Trx.

## Alternativas consideradas

- **React Native / Expo:** acceso nativo a cámara y biometría, pero exige dos tiendas y un ciclo de publicación más lento. Además, no comparte el despliegue de nginx con la web.
- **Capacitor sobre la misma SPA:** queda abierto como paso siguiente si se necesita estar en las tiendas, sin reescribir la app.

## Consecuencias

- Un despliegue y una versión para todos los socios; las correcciones llegan sin pasar por las tiendas.
- Sin biometría nativa ni notificaciones push en iOS antiguos. La selfie del KYC usa la cámara del navegador.
- El SAD y el README de la raíz deben hablar de PWA (corregido en T08).
- Revisar si la institución exige estar en las tiendas o validar identidad con biometría del dispositivo.

# ADR 0009 · Autenticación biométrica local multiplataforma (WebAuthn/FIDO2) y validación de código dactilar como filtro knock-out

- **Estado:** Propuesto (SAD v12 / 2.3.0)
- **Fecha:** 2026-12-26
- **Autores:** Equipo Antera Labs (Arquitectura: Andrés Cárdenas)

## Contexto

La Cooperativa de Ahorro y Crédito Padre Julián Lorente priorizó reforzar la validación de identidad (CU-1.2, CU-1.3 y Nanocrédito Digital v2) mediante:
1. Autenticación biométrica en dispositivo (**huella digital o reconocimiento facial**) para el acceso del socio y la confirmación única del consentimiento LOPDP, compatible con los teléfonos reales de los socios (**iOS, Android, Huawei HMS y Poco/Xiaomi HyperOS/MIUI**).
2. Validación de **cédula + código dactilar** (10 caracteres alfanuméricos del reverso de la cédula ecuatoriana) contra el Registro Civil como **filtro knock-out** previo al scoring.

El **Art. 25 de la LOPDP** clasifica los datos biométricos como datos sensibles, por lo que capturar o almacenar plantillas faciales o dactilares en servidores propios incrementaría drásticamente el riesgo legal y de seguridad.

## Decisión

1. **Biometría 100 % local en enclave seguro del dispositivo (WebAuthn / FIDO2):**
   - `app-socio` (React 19 PWA) utiliza `navigator.credentials.create` / `navigator.credentials.get` con `authenticatorAttachment: 'platform'` y `userVerification: 'required'`.
   - `core-api` expone cuatro endpoints (`/api/v1/auth/biometria/registro/{opciones|verificar}` y `/api/v1/auth/biometria/verificar/{opciones|validar}`) que validan *challenges* de un solo uso, banderas `UP`/`UV`, contador anti-clonación (`sign_count`) y firma criptográfica asimétrica (ES256/RS256).
   - Oracle persiste **únicamente la clave pública** en la nueva tabla `tb_credencial_webauthn` (30 tablas `tb_*`). Cero plantillas biométricas salen del teléfono.
   - Dispositivos sin sensor biométrico degradan limpiamente a **credenciales + OTP**.
2. **Confirmación biométrica única del consentimiento LOPDP (CU-1.3):**
   - `tb_consentimiento_lopdp` añade `verificado_biometria` y `metodo_verificacion`. Se solicita una sola vez por versión vigente del texto.
3. **Código dactilar como filtro knock-out (CU-1.2 y Nanocrédito Digital v2):**
   - `POST /api/v1/solicitudes/{id}/kyc` y `POST /api/v1/movil/solicitudes/{id}/kyc` validan el código dactilar de 10 caracteres contra el adaptador del Registro Civil (simulador con dataset semilla determinístico en pruebas/UAT; API institucional vía VPN Site-to-Site TLS 1.3 en producción).
   - Si no coincide, la solicitud queda **BLOQUEADA (`422 Unprocessable Entity`)** antes de puntuar, sin alterar el GLM v15 ni persistir el código dactilar en claro (solo `codigo_dactilar_validado` y `codigo_dactilar_hash` SHA-256 con salt en `tb_validacion_kyc`).

## Consecuencias

- Cumplimiento estricto del **Art. 25 LOPDP** y **OWASP Mobile M04**.
- En producción se requiere un dominio HTTPS institucional válido (`rpId` de WebAuthn/FIDO2) y el convenio productivo del Registro Civil para consulta de código dactilar.

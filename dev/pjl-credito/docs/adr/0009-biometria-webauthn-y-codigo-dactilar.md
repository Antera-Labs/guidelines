# ADR 0009 · Autenticación biométrica local multiplataforma (WebAuthn/FIDO2) y validación de código dactilar

- **Estado:** Propuesto (SAD v12 / 2.3.0)
- **Fecha:** 2026-12-26
- **Autores:** Equipo Antera Labs (Arquitectura: Andrés Cárdenas · Revisión DevSecOps: Alberto)

## Contexto

La Cooperativa de Ahorro y Crédito Padre Julián Lorente priorizó reforzar la validación de identidad (CU-1.2, CU-1.3 y Nanocrédito Digital v2) mediante:
1. Autenticación biométrica en dispositivo (**huella digital o reconocimiento facial**) para el acceso del socio y la confirmación única del consentimiento LOPDP, compatible con los teléfonos reales de los socios (**iOS, Android, Huawei HMS y Poco/Xiaomi HyperOS/MIUI**).
2. Validación obligatoria de **cédula + código dactilar** (10 caracteres alfanuméricos del reverso de la cédula ecuatoriana) contra el Registro Civil previo al scoring.

El **Art. 25 de la LOPDP** y la normativa **SEPS-CE Art. 5 num. 3** exigen no capturar ni almacenar plantillas faciales o dactilares en servidores propios.

## Decisión

1. **Biometría 100 % local en enclave seguro del dispositivo (WebAuthn / FIDO2):**
   - `app-socio` (React 19 PWA) utiliza `navigator.credentials.create` / `navigator.credentials.get` con `authenticatorAttachment: 'platform'`, `residentKey: 'required'` y `userVerification: 'required'`.
   - `core-api` expone `GET /api/v1/auth/biometria/credenciales`, `DELETE /api/v1/auth/biometria/credenciales/{id}`, `POST /api/v1/auth/biometria/registro/{opciones|verificar}` y `POST /api/v1/auth/biometria/verificar/{opciones|validar}`.
   - **Endurecimiento DevSecOps (OWASP A01/A07/A09 y SEPS-CE Art. 8 num. 8):**
     - Los retos WebAuthn se persisten en Oracle (`int_reto_webauthn`) con consumo atómico de un solo uso para soportar múltiples réplicas de `core-api` (2 a 4 pods).
     - `rpId` y `origenes` permitidos provienen exclusivamente de configuración (`pjl.biometria.rp-id` y `pjl.biometria.origenes`), nunca de la cabecera `Host`.
     - Se verifican `clientData.origin`, `rpIdHash` (`SHA-256(rpId)`), banderas `UP`+`UV`, firma criptográfica (ES256/RS256) y contador anti-clonación estricto (`prevCount > 0` exige `signCount > prevCount`, rechazando vuelta a cero).
     - El registro exige reautenticación con clave actual y rechaza identificadores duplicados (`409 Conflict`, sin `DELETE` cruzado entre socios).
     - `/verificar/opciones` en `LOGIN` público devuelve `allowCredentials: []` y respuesta homogénea para evitar enumeración de cédulas y fuga de `credential_id`.
     - El ingreso biométrico verifica `tb_usuario.bloqueado_hasta`, audita cada fallo (`BIOMETRIA_FALLO`) y el restablecimiento de clave revoca todas las credenciales biométricas activas del socio.
   - Oracle persiste **únicamente la clave pública** en `tb_credencial_webauthn` (30 tablas `tb_*`). Cero plantillas biométricas salen del teléfono.
2. **Confirmación biométrica del consentimiento LOPDP (CU-1.3 · LOPDP Art. 8):**
   - `ConsentimientoServicio.firmar` nunca confía en campos enviados por el cliente (`verificado_biometria` nace en `'N'` con `metodo_verificacion = 'CREDENCIALES'`). Solo el servidor marca `verificado_biometria = 'S'` tras verificar la firma criptográfica WebAuthn.
3. **Código dactilar obligatorio en servidor (CU-1.2 y Nanocrédito Digital v2 · OWASP A04/A06):**
   - `POST /api/v1/solicitudes/{id}/kyc` y `POST /api/v1/movil/solicitudes/{id}/kyc` exigen `codigoDactilar` válido de 10 caracteres alfanuméricos.
   - Solo se persiste el resultado booleano `codigo_dactilar_validado` (`S`/`N`) en `tb_validacion_kyc` (cero texto plano y cero hash reversible — LOPDP Art. 37).
   - La coincidencia PLA/FT tiene prioridad: bloquea la solicitud aunque el código falle o el Registro Civil no lo entregue.
   - Son 5 intentos por solicitud. Agotados, el Jefe de Agencia puede autorizar otros 5 en `POST /api/v1/solicitudes/{id}/kyc/desbloqueo`, con un motivo que queda en `tb_auditoria`. La cooperativa debe confirmar ese rol.
   - Un código mal digitado responde `422` con `CODIGO_DACTILAR_INVALIDO` permitiendo reintentos sin bloquear la solicitud ni mezclar con `BLOQUEADA_PLA_FT`. Si el Registro Civil no devuelve el dato, responde `502` como error del servicio externo.

## Consecuencias y Prerrequisitos antes de Producción

- Cumplimiento estricto de **LOPDP Art. 8, 25 y 37**, **OWASP A01/A04/A06/A07/A09** y **SEPS-CE Art. 5 num. 3 / Art. 8 num. 8**.
- Antes de pasar a producción, la cooperativa debe:
  1. Configurar el dominio HTTPS institucional fijo (`PJL_BIOMETRIA_RP_ID` y `PJL_BIOMETRIA_ORIGENES`) y el convenio productivo del Registro Civil.
  2. Definir con el Oficial de Protección de Datos si corresponde una **Evaluación de Impacto (EIPD · LOPDP Art. 42)**.
  3. Actualizar la versión del texto legal de consentimiento LOPDP (actualmente `2026.1`) para incluir explícitamente la verificación biométrica local y el código dactilar.

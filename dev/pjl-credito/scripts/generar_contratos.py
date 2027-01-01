"""Contratos compartidos de PJL Crédito (SAD v2.1.0 §2, §7.3 y §8.2, capa «6. Compartidos»).

Genera desde una sola definición:
  docs/openapi-v1.yaml     contrato OpenAPI 3.1 de core-api
  shared/contracts/src/index.ts        tipos de @pjl/shared-contracts
  y copia index.ts a las dos apps (su imagen Docker solo ve su carpeta):
  web-trx/src/app/nucleo/contratos.ts, app-socio/src/contratos.ts
La prueba ContratoOpenApiTest de core-api exige que el YAML cubra todos los endpoints.
Uso: python3 scripts/generar_contratos.py [--verificar]   (--verificar: falla si algo cambió)
"""
import json, re, sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
VERIFICAR = "--verificar" in sys.argv
PERSONAL = "ASESOR, ANALISTA, RIESGO, COMITE, OPERACIONES, JEFE_AGENCIA, CARTERA, COBRANZA, CUMPLIMIENTO, ADMIN"
# Lecturas con datos personales: mismos roles que frontera/Acceso.groovy (mínimo privilegio)
CORE = "ASESOR, ANALISTA"
EXPEDIENTE = "ASESOR, ANALISTA, RIESGO, COMITE, OPERACIONES, JEFE_AGENCIA, CUMPLIMIENTO, ADMIN"
CARTERA = "CARTERA, COBRANZA, OPERACIONES, RIESGO, ANALISTA, COMITE, JEFE_AGENCIA, ADMIN"
E = []  # (método, ruta, etiqueta, resumen, roles, cuerpo, código, cu/sd)
# Códigos adicionales exigidos por la Tabla 7.3 del SAD (además de 401/403/409/422 genéricos)
EXTRA = {
    ("post", "/auth/login"): {"401": "Credenciales incorrectas o cuenta bloqueada (misma respuesta)", "403": "INGRESO_LOCAL_CERRADO: el personal entra por el proveedor de identidad", "429": "Demasiados fallos desde la misma IP (con Retry-After)"},
    ("put", "/movil/alias"): {"409": "ALIAS_EN_USO", "422": "Alias con otra forma o clave actual equivocada (cuenta para el bloqueo del ingreso)", "429": "Demasiados fallos desde la misma IP (con Retry-After)"},
    ("post", "/auth/biometria/transaccion/opciones"): {"403": "SEGUNDO_FACTOR_REQUERIDO: el socio no tiene una credencial activa", "422": "Datos no válidos"},
    ("post", "/movil/solicitudes/{id}/aceptacion"): {"403": "SEGUNDO_FACTOR_REQUERIDO: falta la confirmación biométrica o no corresponde a esta oferta", "409": "La oferta cambió, ya se aceptó o no está lista"},
    ("post", "/auth/renovar"): {"401": "Sin sesión, sesión cerrada o duración máxima cumplida (SESION_MAXIMA)", "409": "La sesión es del proveedor de identidad"},
    ("post", "/auth/clave"): {"409": "La cuenta la administra el proveedor de identidad", "422": "Clave actual equivocada (cuenta para el bloqueo del ingreso) o clave nueva que no cumple las reglas", "429": "Demasiados fallos desde la misma IP"},
    ("delete", "/auth/biometria/credenciales/{id}"): {"401": "Sin sesión, o NO_AUTORIZADO: la clave actual no es correcta (cuenta para el bloqueo del ingreso)", "404": "No es una credencial activa del socio", "429": "Demasiados fallos desde la misma IP"},
    ("post", "/auth/recuperar/restablecer"): {"410": "Enlace vencido, usado o inválido"},
    ("post", "/auth/recuperar/desbloquear"): {"410": "Enlace vencido, usado o inválido"},
    ("post", "/solicitudes"): {"403": "Sin consentimiento LOPDP vigente (SD-01)"},
    ("post", "/solicitudes/{id}/kyc"): {"422": "Coincidencia PLA/FT (solicitud BLOQUEADA) o CODIGO_DACTILAR_INVALIDO (hasta 5 intentos, sin bloquear la solicitud)",
                                        "502": "Registro Civil o listas no disponibles, o sin código dactilar"},
    ("put", "/decisiones/{id}/condiciones"): {"422": "El monto supera el aprobado o la cuota supera la capacidad de pago (indica el monto máximo). Se conserva la oferta anterior"},
    ("post", "/movil/solicitudes/{id}/kyc"): {"422": "REVISION_CUMPLIMIENTO (resultado EN_REVISION, sin detalle) o CODIGO_DACTILAR_INVALIDO (hasta 5 intentos, sin bloquear la solicitud)",
                                              "502": "Registro Civil o listas no disponibles, o sin código dactilar"},
    ("post", "/movil/solicitudes"): {"403": "Sin consentimiento LOPDP vigente (SD-01)", "409": "Solicitud equivalente en trámite o MAXIMO_SOLICITUDES"},
    ("post", "/movil/solicitudes/{id}/documentos"): {"422": "ARCHIVO_NO_VALIDO (el contenido no corresponde al formato o no pasó el antivirus) o TIPO_NO_PERMITIDO (lo carga la cooperativa)",
                                                     "503": "ANTIVIRUS_NO_DISPONIBLE: no se guardó"},
    ("post", "/solicitudes/{id}/documentos"): {"422": "ARCHIVO_NO_VALIDO (el contenido no corresponde al formato o no pasó el antivirus) o regla de negocio",
                                               "503": "ANTIVIRUS_NO_DISPONIBLE: no se guardó"},
    ("get", "/textos/{tipo}"): {"404": "No hay un texto de ese tipo"},
    ("post", "/movil/consentimientos"): {"409": "TEXTO_DESACTUALIZADO: el texto cambió, hay que leerlo de nuevo"},
    ("post", "/movil/consentimientos/{id}/revocacion"): {"404": "No es una autorización vigente del socio"},
    ("post", "/socios/{id}/consentimiento/revocacion"): {"404": "El socio no es de la agencia o no tiene una autorización vigente"},
    ("post", "/movil/pedidos"): {"404": "La solicitud no es del socio", "409": "PEDIDO_ABIERTO o la solicitud no admite una revisión"},
    ("get", "/movil/pedidos/{id}"): {"404": "El pedido no es del socio"},
    ("post", "/pedidos-titular"): {"404": "El socio no es de la agencia", "409": "PEDIDO_ABIERTO o la solicitud no admite una revisión"},
    ("put", "/pedidos-titular/{id}/respuesta"): {"403": "Rol que no responde ese tipo",
                                                 "409": "El pedido ya fue respondido, MISMA_PERSONA (ya decidió el caso o fijó sus condiciones) o CONFLICTO_INTERES", "422": "Respuesta sin motivo, o sin plazo de conservación aprobado para eliminar"},
    ("post", "/solicitudes/{id}/datos-externos"): {"403": "Consentimiento LOPDP revocado o vencido", "502": "Buró o SB/SEPS no disponibles"},
    ("post", "/formalizaciones"): {"422": "Sin confirmar las firmas contra la cédula, operación de origen inválida o Monto Esperado fuera de rango"},
    ("post", "/desembolsos"): {"409": "Desistida, no aprobada, desembolso duplicado, MISMA_PERSONA (creó, falló o fijó condiciones), CONFLICTO_INTERES o PENDIENTE_REGISTRO (acreditado; falta registrarlo)"},
    ("put", "/decisiones/{id}/comite/fallo"): {"409": "Estado no admite la acción, MISMA_PERSONA (creó la solicitud) o CONFLICTO_INTERES"},
    ("put", "/desembolsos/{id}/legalizacion"): {"409": "MISMA_PERSONA (hizo el desembolso) o CONFLICTO_INTERES"},
    ("post", "/cartera/{id}/pagos"): {"409": "COMPROBANTE_REPETIDO, clave usada en otro pago o CONFLICTO_INTERES",
                                      "422": "CLAVE_REUTILIZADA: la clave ya se usó con otro monto"},
    ("post", "/cartera/{id}/recaudos"): {"409": "COMPROBANTE_REPETIDO o CONFLICTO_INTERES"},
    ("post", "/recaudos/{id}/confirmacion"): {"409": "Ya resuelto, MISMA_PERSONA, COMPROBANTE_REPETIDO o CONFLICTO_INTERES"},
    ("post", "/recaudos/{id}/rechazo"): {"409": "Ya resuelto, MISMA_PERSONA o CONFLICTO_INTERES"},
    ("post", "/socios/{id}/contacto"): {"429": "Demasiados pedidos en 24 horas"},
    ("post", "/movil/contacto"): {"429": "Demasiados pedidos en 24 horas"},
    ("post", "/socios/{id}/contacto/confirmacion"): {"422": "CODIGO_INVALIDO: equivocado (5 intentos) o vencido (15 minutos)"},
    ("post", "/movil/contacto/confirmacion"): {"422": "CODIGO_INVALIDO: equivocado (5 intentos) o vencido (15 minutos)"},
    ("post", "/movil/creditos/{id}/pagos"): {"422": "CLAVE_REUTILIZADA (la clave ya pidió otro monto: no se cobra nada) o regla de negocio",
                                             "403": "SEGUNDO_FACTOR_REQUERIDO: falta la confirmación biométrica o no corresponde a este pago", "409": "Otro pago del crédito está en curso (se repite con la misma clave), PAGO_POR_CONFIRMAR (hay otro cobro sin confirmar), PAGO_RESUELTO (no hay nada que confirmar) o PENDIENTE_REGISTRO (cobrado; falta registrarlo)",
                                             "502": "El core no respondió: se repite con la misma clave"},
}
# Cabeceras propias de una operación
CABECERAS = {
    ("post", "/movil/creditos/{id}/pagos"): [{
        "name": "Idempotency-Key", "in": "header", "required": True, "schema": {"type": "string", "pattern": "^[A-Za-z0-9-]{16,64}$"},
        "description": "Clave única del pago. Un reintento con la misma clave y el mismo monto devuelve el pago ya hecho, sin cobrarlo otra vez; con otro monto responde 422."}],
}


def e(m, r, t, s, roles, cuerpo=None, codigo="200", sd=""):
    E.append((m, r, t, s, roles, cuerpo, codigo, sd))


# Autenticación y soporte
e("post", "/auth/login", "Autenticación", "Ingreso: devuelve un JWT RS256", "público", "Login")
e("post", "/auth/renovar", "Autenticación", "Alarga la sesión en uso con un token nuevo, hasta la duración máxima desde el ingreso", "autenticado")
e("post", "/auth/salir", "Autenticación", "Cierra en el servidor todas las sesiones de la cuenta, también en otros dispositivos", "autenticado", None, "204")
e("get", "/auth/yo", "Autenticación", "Datos de la sesión, con el ingreso anterior y la fecha en que vence la clave", "autenticado")
e("post", "/auth/clave", "Autenticación", "Cambia la clave propia, cierra las demás sesiones y devuelve el token que sigue. Con la clave vencida, las demás rutas responden 403 CLAVE_VENCIDA", "autenticado", "CambioClave")
e("get", "/auth/demo", "Autenticación", "Cuentas de demostración (perfil simulador)", "público")
e("post", "/auth/recuperar", "Autenticación", "Pide el enlace para crear una clave nueva", "público", "Objeto", "202")
e("post", "/auth/recuperar/verificar", "Autenticación", "Comprueba el enlace", "público", "Objeto")
e("post", "/auth/recuperar/restablecer", "Autenticación", "Guarda la clave nueva", "público", "Objeto")
e("post", "/auth/recuperar/desbloquear", "Autenticación", "Quita el bloqueo del ingreso con el enlace del aviso", "público", "Objeto")
e("get", "/auth/biometria/credenciales", "Autenticación", "Lista las credenciales WebAuthn/FIDO2 del socio (sin plantillas biométricas, ADR 0009)", "SOCIO")
e("delete", "/auth/biometria/credenciales/{id}", "Autenticación", "Da de baja una credencial WebAuthn/FIDO2 propia del socio, que confirma su clave actual", "SOCIO", "ClaveActual", "204")
e("post", "/auth/biometria/registro/opciones", "Autenticación", "Genera challenge WebAuthn/FIDO2 persistido en Oracle para enrolar biometría local", "SOCIO", "Objeto")
e("post", "/auth/biometria/registro/verificar", "Autenticación", "Registra la clave pública SPKI del dispositivo en tb_credencial_webauthn (Art. 25 LOPDP)", "SOCIO", "Objeto", "201")
e("post", "/auth/biometria/verificar/opciones", "Autenticación", "Genera challenge WebAuthn/FIDO2 para login biométrico o confirmación LOPDP", "público", "Objeto")
e("post", "/auth/biometria/verificar/validar", "Autenticación", "Valida firma criptográfica WebAuthn/FIDO2; emite JWT RS256 (LOGIN) o marca LOPDP verificado", "público", "Objeto")
e("post", "/auth/biometria/transaccion/opciones", "Autenticación", "Reto WebAuthn de un solo uso, ligado a un pago o a la aceptación de una oferta por ese monto", "SOCIO", "OperacionSegundoFactor")
e("get", "/info/productos", "Información", "Productos publicados en la nube privada", "público")
e("get", "/info/agencias", "Información", "Agencias", "público")
e("get", "/info/avisos", "Información", "Avisos", "público")
e("post", "/info/simulacion", "Información", "Simulador de cuota", "público", "Objeto")
# LOPDP: el servicio limita además lo que ve y responde cada rol
LOPDP = "Datos personales (LOPDP)"
e("get", "/textos/{tipo}", LOPDP, "Texto publicado con su versión y huella: AUTORIZACION o AVISO", "público")
e("post", "/socios/{id}/consentimiento/revocacion", LOPDP, "Revoca en la agencia todas las autorizaciones vigentes del socio y suspende sus solicitudes en trámite", "ASESOR, JEFE_AGENCIA", "RevocacionAgencia")
e("get", "/pedidos-titular", LOPDP, "Pedidos del titular (?estado=RECIBIDO o RESUELTO): Cumplimiento, todos; el jefe, los de su agencia; el comité, las impugnaciones", "CUMPLIMIENTO, JEFE_AGENCIA, COMITE")
e("post", "/pedidos-titular", LOPDP, "Registra en la agencia un pedido firmado por el socio", "ASESOR, JEFE_AGENCIA", "PedidoTitularAgencia", "201")
e("put", "/pedidos-titular/{id}/respuesta", LOPDP, "Responde con motivo: aceptar elimina los expedientes sin crédito o lleva la impugnación al comité", "CUMPLIMIENTO, COMITE", "RespuestaPedido")
e("get", "/panel", "Web Trx", "Indicadores, KPI por etapa y alertas (las listas con nombres van vacías para los roles que no leen expedientes o cartera)", PERSONAL)
e("get", "/catalogos/etapas", "Web Trx", "Etapas y subetapas del Value Stream", PERSONAL)
e("get", "/catalogos/productos", "Web Trx", "Tarifario vigente", PERSONAL)
e("get", "/core/socios/{cedula}", "Web Trx", "Prellenado: core bancario, ficha y LOPDP", CORE)
# SD-01
e("get", "/solicitudes", "CU-01 Solicitud y captación", "Bandeja de solicitudes", EXPEDIENTE)
e("post", "/solicitudes", "CU-01 Solicitud y captación", "CU-1.1 Recepción de solicitud. El correo y el celular de un socio que ya existe no cambian aquí", "ASESOR, ANALISTA", "Solicitud", "201", "SD-01")
e("get", "/solicitudes/{id}", "CU-01 Solicitud y captación", "Expediente completo", EXPEDIENTE)
e("patch", "/solicitudes/{id}", "CU-05 Formalización y desembolso", "[cliente rechaza] Marca la solicitud como DESISTIDA", "ASESOR, ANALISTA, OPERACIONES", "Desistimiento", "200", "SD-05")
e("post", "/solicitudes/{id}/kyc", "CU-01 Solicitud y captación", "CU-1.2 KYC: cédula y código dactilar (10 caracteres) contra Registro Civil y listas PLA/FT; 422 si queda bloqueada (ADR 0009)", "ASESOR, ANALISTA", "Objeto", "200", "SD-01")
e("post", "/solicitudes/{id}/kyc/desbloqueo", "CU-01 Solicitud y captación", "CU-1.2 El Jefe de Agencia autoriza nuevos intentos de código dactilar, con motivo (complementario a la Tabla 7.3)", "JEFE_AGENCIA", "DesbloqueoKyc", "200", "SD-01")
e("put", "/solicitudes/{id}/cumplimiento", "CU-01 Solicitud y captación", "CU-1.2 Cumplimiento descarta o confirma una coincidencia en listas, con motivo; no la resuelve quien hizo el KYC", "CUMPLIMIENTO", "RevisionCumplimiento", "200", "SD-01")
e("put", "/solicitudes/{id}/fecha-nacimiento", "CU-01 Solicitud y captación", "CU-1.2 Corrige la fecha de nacimiento con la del Registro Civil mientras no haya identidad aprobada", "JEFE_AGENCIA", "CorreccionFechaNacimiento", "200", "SD-01")
e("post", "/solicitudes/{id}/documentos", "CU-01 Solicitud y captación", "CU-1.3 Recolección documental (multipart: tipo, archivo; con RESPALDO_GARANTIA, garantía y valor)", "ASESOR, ANALISTA", "Documento", "201", "SD-01")
e("get", "/solicitudes/{id}/documentos/{idDocumento}/archivo", "CU-01 Solicitud y captación", "Descarga un documento del expediente digital", EXPEDIENTE)
e("put", "/solicitudes/{id}/documentos/{idDocumento}/revision", "CU-01 Solicitud y captación", "CU-1.3 Valida o rechaza un documento; lo hace una persona distinta de quien lo cargó", "ANALISTA, OPERACIONES", "RevisionDocumento", "200", "SD-01")
e("post", "/socios/{id}/contacto", "Web Trx", "Pide cambiar el correo o el celular del socio: envía un código a su correo actual; sin correo registrado, solo el Jefe de Agencia, con motivo", "ASESOR, JEFE_AGENCIA", "CambioContacto", "202")
e("post", "/socios/{id}/contacto/confirmacion", "Web Trx", "Aplica el cambio de contacto con el código que recibió el socio", "ASESOR, JEFE_AGENCIA", "ConfirmacionContacto")
# SD-02
e("post", "/solicitudes/{id}/datos-internos", "CU-02 Recolección y consolidación", "CU-2.1 Validar datos internos (core)", "ANALISTA", None, "200", "SD-02")
e("post", "/solicitudes/{id}/datos-externos", "CU-02 Recolección y consolidación", "CU-2.2 y CU-2.3: re-verifica LOPDP, buró y SB/SEPS en paralelo, consolida; publica DatosConsolidados (SD-03 y CU-4.1 tras el commit, en segundo plano: el dictamen se lee en el expediente)", "ANALISTA", None, "200", "SD-02")
# SD-04
e("post", "/decisiones/{id}/comite", "CU-04 Decisión crediticia", "CU-4.2 Deriva el caso al comité", "ANALISTA, RIESGO", "Derivacion", "200", "SD-04")
e("put", "/decisiones/{id}/comite/fallo", "CU-04 Decisión crediticia", "CU-4.2 Fallo del comité", "COMITE", "Fallo", "200", "SD-04")
e("put", "/decisiones/{id}/condiciones", "CU-04 Decisión crediticia", "CU-4.3 Define tasa, plazo, cupo y garantías; la oferta informa el seguro de desgravamen", "ANALISTA", "Condiciones", "200", "SD-04")
# SD-05
e("post", "/formalizaciones/validar", "CU-05 Formalización y desembolso", "CU-5.1 Validar expediente: aprobación, ficha del core y declaraciones PEPS", "OPERACIONES", "Desembolso", "200", "SD-05")
e("post", "/formalizaciones", "CU-05 Formalización y desembolso", "CU-5.2 [cliente acepta] Instrumentar y firmar según el tipo de operación", "OPERACIONES", "Formalizacion", "200", "SD-05")
e("post", "/desembolsos", "CU-05 Formalización y desembolso", "CU-5.3 Desembolsa el Monto Esperado (débito de desgravamen) y genera la tabla de amortización", "OPERACIONES", "Desembolso", "201", "SD-05")
e("put", "/desembolsos/{id}/legalizacion", "CU-05 Formalización y desembolso", "CU-5.3 El Jefe de Agencia legaliza y carga el pagaré (complementario a la Tabla 7.3)", "JEFE_AGENCIA", None, "200", "SD-05")
# SD-06
e("get", "/cartera", "CU-06 Seguimiento y cobranza", "CU-6.1 Cartera activa (LST_CARTERA_ACTIVA)", CARTERA)
e("get", "/cartera/{id}", "CU-06 Seguimiento y cobranza", "Detalle del crédito", CARTERA)
e("post", "/cartera/{id}/pagos", "CU-06 Seguimiento y cobranza", "Pago en ventanilla con su comprobante; repetir la clave devuelve el mismo pago", "OPERACIONES", "Pago")
e("post", "/cartera/{id}/recaudos", "CU-06 Seguimiento y cobranza", "CU-6.2 El gestor propone lo que recaudó en un caso asignado; no cambia el crédito hasta que se confirme", "COBRANZA", "Recaudo", "201", "SD-06")
e("get", "/recaudos", "CU-06 Seguimiento y cobranza", "Recaudos por estado (PROPUESTO, CONFIRMADO o RECHAZADO); COBRANZA solo ve los suyos", "OPERACIONES, CARTERA, COBRANZA")
e("post", "/recaudos/{id}/confirmacion", "CU-06 Seguimiento y cobranza", "Confirma el recaudo y registra el pago; no lo hace quien lo propuso", "OPERACIONES")
e("post", "/recaudos/{id}/rechazo", "CU-06 Seguimiento y cobranza", "Rechaza el recaudo, con motivo; no lo hace quien lo propuso", "OPERACIONES", "RechazoRecaudo")
e("post", "/cobranzas", "CU-06 Seguimiento y cobranza", "CU-6.2 Asigna el caso a un gestor", "CARTERA", "Asignacion", "201", "SD-06")
e("put", "/cobranzas/{id}", "CU-06 Seguimiento y cobranza", "CU-6.2 El gestor ejecuta la gestión", "COBRANZA, CARTERA", "Gestion", "200", "SD-06")
e("get", "/cobranzas/gestores", "CU-06 Seguimiento y cobranza", "Gestores de cobranza activos", "CARTERA")
e("get", "/cobranzas/visitas", "CU-06 Seguimiento y cobranza", "CU-6.2 Deudores con más de 90 días (LST_MORA_4M)", "COBRANZA, CARTERA, ADMIN")
e("get", "/alertas", "CU-06 Seguimiento y cobranza", "Alertas tempranas abiertas", "COBRANZA, CARTERA, RIESGO, ADMIN")
e("post", "/alertas/{id}/atencion", "CU-06 Seguimiento y cobranza", "Marca una alerta como atendida", "COBRANZA, CARTERA, RIESGO", None, "204")
e("get", "/provisiones", "CU-06 Seguimiento y cobranza", "CU-6.3 Provisiones del período", "CARTERA, RIESGO, ANALISTA, COMITE, JEFE_AGENCIA, ADMIN")
LECTORES = "CARTERA, RIESGO, ANALISTA, COMITE, JEFE_AGENCIA, ADMIN"
e("get", "/reportes/diarios", "CU-06 Seguimiento y cobranza", "CU-6.3 Reportes diarios de gestión y pérdida esperada (los genera el programador)", LECTORES)
e("get", "/reportes/diarios/{fecha}", "CU-06 Seguimiento y cobranza", "CU-6.3 Reporte del día de cierre (AAAA-MM-DD)", LECTORES)
e("get", "/reportes/nanocredito/backtesting", "CU-06 Seguimiento y cobranza", "Backtesting del Nanocrédito por nivel: PD y pérdida esperadas frente a las reales", LECTORES)
e("get", "/operaciones-core", "Operación", "Acreditaciones y débitos pedidos al core sin resultado confirmado (ABIERTA o POR_CONFIRMAR); la cuenta, solo sus 4 últimos dígitos", "OPERACIONES, RIESGO")
e("get", "/mensajes-salida", "Operación", "Mensajes hacia el ESB por estado (por defecto FALLIDO), sin su carga", "OPERACIONES")
e("post", "/mensajes-salida/{id}/reenvio", "Operación", "Devuelve a la cola un mensaje FALLIDO, con motivo auditado", "OPERACIONES", "ReenvioMensaje", "204")
# Parámetros institucionales versionados (10 §A): doble control, vigencia y auditoría
e("get", "/parametros", "Parámetros institucionales", "Definiciones, valor vigente, origen (OFICIAL / SINTETICO_UAT) e historial", "RIESGO, ANALISTA, COMITE, OPERACIONES, ADMIN")
e("post", "/parametros/{codigo}/versiones", "Parámetros institucionales", "Propone una versión (sin efecto hasta su aprobación)", "RIESGO, ADMIN", "ParametroVersion", "201")
e("put", "/parametros/versiones/{id}/aprobacion", "Parámetros institucionales", "Aprueba o rechaza un alta o un retiro propuestos; quien propone no aprueba (doble control) y nada rige hacia atrás", "ADMIN", "ParametroDecision")
e("put", "/parametros/versiones/{id}/retiro", "Parámetros institucionales", "Propone retirar una versión vigente, que sigue rigiendo hasta que otra persona apruebe el retiro", "RIESGO, ADMIN", "Derivacion")
# Canal móvil
for m, r, s, c, cod in [
    ("get", "/movil/inicio", "Inicio del socio; si los avisos fallan, responde igual con avisosDisponibles en false", None, "200"),
    ("get", "/movil/solicitudes", "Solicitudes del socio", None, "200"),
    ("get", "/movil/solicitudes/{id}", "Detalle de una solicitud propia", None, "200"),
    ("post", "/movil/solicitudes", "CU-1.1 Solicitud desde la app, con la firma LOPDP", "Objeto", "201"),
    ("patch", "/movil/solicitudes/{id}", "[cliente rechaza] El socio desiste", "Desistimiento", "200"),
    ("post", "/movil/solicitudes/{id}/kyc", "CU-1.2 KYC desde la app (cédula + código dactilar contra Registro Civil)", "Objeto", "200"),
    ("post", "/movil/solicitudes/{id}/documentos", "CU-1.3 Documentos desde la app", "Documento", "201"),
    ("post", "/movil/solicitudes/{id}/envio", "Envía la solicitud: SD-02; SD-03 y CU-4.1 siguen en segundo plano y el dictamen se lee en el detalle", None, "200"),
    ("post", "/movil/solicitudes/{id}/aceptacion", "El socio acepta la oferta", "AceptacionOferta", "200"),
    ("get", "/movil/creditos/{id}", "Crédito del socio; pagoPorConfirmar trae el monto y el estado del cobro sin confirmar, o null", None, "200"),
    ("post", "/movil/creditos/{id}/pagos", "Pago desde la app (débito en el core)", "PagoMovil", "200"),
    ("put", "/movil/alias", "Elige el nombre con el que ingresa el socio; la cédula deja de servir para entrar", "Alias", "200"),
    ("get", "/movil/avisos", "Avisos de ingresos, pagos, desembolsos y cambios de clave o de contacto del socio", None, "200"),
    ("put", "/movil/avisos/leidos", "Marca como leídos los avisos del socio", None, "204"),
    ("post", "/movil/contacto", "Pide cambiar el correo o el celular propios: envía un código al correo actual", "CambioContacto", "202"),
    ("post", "/movil/contacto/confirmacion", "Aplica el cambio de contacto con el código recibido", "ConfirmacionContacto", "200"),
    ("get", "/movil/consentimientos", "Autorizaciones LOPDP", None, "200"),
    ("post", "/movil/consentimientos", "Firma la autorización LOPDP que el socio leyó", "FirmaAutorizacion", "201"),
    ("post", "/movil/consentimientos/{id}/revocacion", "Revoca todas las autorizaciones vigentes y suspende las solicitudes en trámite", None, "200"),
    ("get", "/movil/pedidos", "Pedidos LOPDP del socio, con su respuesta", None, "200"),
    ("post", "/movil/pedidos", "Pide acceso, rectificación, eliminación, oposición, portabilidad o la revisión de un rechazo; vence a los 15 días", "PedidoNuevo", "201"),
    ("get", "/movil/pedidos/{id}", "Un pedido propio", None, "200"),
    ("get", "/movil/datos", "Copia de los datos del socio (acceso y portabilidad)", None, "200"),
]:
    e(m, r, "Canal móvil (socio)", s, "SOCIO", c, cod)

TIPOS_PEDIDO = ["ACCESO", "RECTIFICACION", "ELIMINACION", "OPOSICION", "PORTABILIDAD", "IMPUGNACION"]
ESQUEMAS = {
    "Objeto": {"type": "object", "additionalProperties": True},
    "Error": {"type": "object", "description": "application/problem+json", "properties": {
        "type": {"type": "string"}, "title": {"type": "string"}, "status": {"type": "integer"}, "detail": {"type": "string"}, "codigo": {"type": "string"}}},
    "Login": {"type": "object", "required": ["usuario", "clave"], "properties": {
        "usuario": {"type": "string"}, "clave": {"type": "string", "format": "password"}, "app": {"type": "string", "enum": ["web", "movil"]}}},
    "Alias": {"type": "object", "required": ["alias", "claveActual"], "properties": {
        "alias": {"type": "string", "minLength": 4, "maxLength": 40, "pattern": "^(?![0-9]+$)[A-Za-z0-9.-]{4,40}$"}, "claveActual": {"type": "string", "format": "password"}}},
    "OperacionSegundoFactor": {"type": "object", "required": ["operacion", "referencia", "monto"], "properties": {
        "operacion": {"type": "string", "enum": ["PAGO", "ACEPTACION"]}, "referencia": {"type": "integer", "description": "Id del crédito o de la solicitud"},
        "monto": {"type": "number", "description": "Monto del pago o monto aprobado de la oferta"}}},
    "SegundoFactor": {"type": "object", "required": ["idReto", "asercion"], "properties": {
        "idReto": {"type": "string"}, "asercion": {"type": "object", "required": ["credentialId", "clientDataJSON", "authenticatorData", "signature"], "properties": {
            "credentialId": {"type": "string"}, "clientDataJSON": {"type": "string"}, "authenticatorData": {"type": "string"}, "signature": {"type": "string"}}}}},
    "ClaveActual": {"type": "object", "required": ["clave"], "properties": {"clave": {"type": "string", "format": "password", "description": "Clave actual del socio"}}},
    "CambioClave": {"type": "object", "required": ["claveActual", "claveNueva"], "properties": {
        "claveActual": {"type": "string", "format": "password"}, "claveNueva": {"type": "string", "format": "password", "minLength": 10}}},
    "Solicitud": {"type": "object", "required": ["cedula", "idProducto", "monto", "plazoMeses", "destino"], "properties": {
        "cedula": {"type": "string", "pattern": "^\\d{10}$"}, "idSocio": {"type": "integer"}, "idProducto": {"type": "integer"}, "monto": {"type": "number"},
        "plazoMeses": {"type": "integer"}, "destino": {"type": "string"}, "autorizacion": {"$ref": "#/components/schemas/Objeto"},
        "socio": {"$ref": "#/components/schemas/Objeto"}, "actividades": {"type": "array", "items": {"$ref": "#/components/schemas/Objeto"}},
        "situacion": {"$ref": "#/components/schemas/Objeto"}}},
    "Documento": {"type": "object", "required": ["tipo", "archivo"], "properties": {
        "tipo": {"type": "string", "enum": ["CEDULA", "ROL_PAGOS", "DECLARACION_SRI", "RUC_RISE", "PLANILLA_SERVICIO", "RESPALDO_GARANTIA", "CONTRATO", "PAGARE", "OTRO"]},
        "archivo": {"type": "string", "format": "binary"},
        "garantia": {"type": "string", "enum": ["A11", "A12", "A13"]}, "valorGarantia": {"type": "number", "minimum": 0.01}}},
    "RevisionDocumento": {"type": "object", "required": ["resultado"], "properties": {
        "resultado": {"type": "string", "enum": ["VALIDADO", "RECHAZADO"]}, "observacion": {"type": "string", "maxLength": 400}}},
    "Desistimiento": {"type": "object", "required": ["estado"], "properties": {
        "estado": {"type": "string", "enum": ["DESISTIDA"]}, "motivo": {"type": "string"}}},
    "Derivacion": {"type": "object", "properties": {"motivo": {"type": "string"}}},
    "ReenvioMensaje": {"type": "object", "required": ["motivo"], "properties": {"motivo": {"type": "string", "minLength": 10, "maxLength": 300}}},
    "DesbloqueoKyc": {"type": "object", "required": ["motivo"], "properties": {"motivo": {"type": "string", "minLength": 10, "maxLength": 400}}},
    "RevisionCumplimiento": {"type": "object", "required": ["resultado", "motivo"], "properties": {
        "resultado": {"type": "string", "enum": ["DESCARTADA", "CONFIRMADA"]}, "motivo": {"type": "string", "minLength": 10, "maxLength": 400}}},
    "CorreccionFechaNacimiento": {"type": "object", "required": ["motivo"], "properties": {"motivo": {"type": "string", "minLength": 10, "maxLength": 400}}},
    "ParametroVersion": {"type": "object", "required": ["valor", "origen"], "properties": {
        "valor": {"type": "number"}, "origen": {"type": "string", "enum": ["OFICIAL", "SINTETICO_UAT"]},
        "idProducto": {"type": "integer"}, "documentoRespaldo": {"type": "string", "maxLength": 200},
        "vigenteDesde": {"type": "string", "format": "date"}, "vigenteHasta": {"type": "string", "format": "date"},
        "motivo": {"type": "string", "maxLength": 400}}},
    "ParametroDecision": {"type": "object", "required": ["decision"], "properties": {
        "decision": {"type": "string", "enum": ["APROBAR", "RECHAZAR"]}, "motivo": {"type": "string"}}},
    "FirmaAutorizacion": {"type": "object", "required": ["acepta", "versionTexto", "huellaTexto"], "properties": {
        "acepta": {"type": "boolean"}, "versionTexto": {"type": "string", "maxLength": 10}, "huellaTexto": {"type": "string", "minLength": 64, "maxLength": 64}}},
    "RevocacionAgencia": {"type": "object", "required": ["respaldo"], "properties": {"respaldo": {"type": "string", "minLength": 5, "maxLength": 120}}},
    "PedidoNuevo": {"type": "object", "required": ["tipo"], "properties": {
        "tipo": {"type": "string", "enum": TIPOS_PEDIDO}, "idSolicitud": {"type": "integer", "description": "Solo con IMPUGNACION"},
        "motivo": {"type": "string", "minLength": 10, "maxLength": 1000, "description": "Obligatorio en RECTIFICACION, OPOSICION e IMPUGNACION"}}},
    "PedidoTitularAgencia": {"type": "object", "required": ["idSocio", "tipo", "respaldo"], "properties": {
        "idSocio": {"type": "integer"}, "tipo": {"type": "string", "enum": TIPOS_PEDIDO}, "idSolicitud": {"type": "integer"},
        "motivo": {"type": "string", "minLength": 10, "maxLength": 1000}, "respaldo": {"type": "string", "minLength": 5, "maxLength": 120}}},
    "RespuestaPedido": {"type": "object", "required": ["resultado", "respuesta"], "properties": {
        "resultado": {"type": "string", "enum": ["ACEPTADO", "NEGADO"]}, "respuesta": {"type": "string", "minLength": 10, "maxLength": 1000}}},
    "Fallo": {"type": "object", "required": ["dictamen", "motivo", "acta", "votosFavor", "votosContra"], "properties": {
        "dictamen": {"type": "string", "enum": ["APROBADO", "RECHAZADO"]}, "motivo": {"type": "string", "minLength": 10},
        "acta": {"type": "string", "maxLength": 120}, "votosFavor": {"type": "integer", "minimum": 0, "maximum": 99},
        "votosContra": {"type": "integer", "minimum": 0, "maximum": 99, "description": "La mayoría de los votos debe corresponder al dictamen; un empate no decide"},
        "montoAprobado": {"type": "number"}, "plazo": {"type": "integer"}}},
    "Condiciones": {"type": "object", "properties": {
        "montoAprobado": {"type": "number"}, "plazoMeses": {"type": "integer"},
        "tipoGarantia": {"type": "string", "enum": ["SOBRE_FIRMAS", "GARANTE_PERSONAL", "HIPOTECARIA", "PRENDARIA", "AHORRO_ENCAJE"]},
        "detalleGarantia": {"type": "string"}}},
    "Formalizacion": {"type": "object", "required": ["idSolicitud", "version"], "properties": {
        "idSolicitud": {"type": "integer"}, "version": {"type": "integer", "minimum": 1},
        "contratoFirmado": {"type": "boolean"}, "pagareFirmado": {"type": "boolean"},
        "firmasValidadas": {"type": "boolean", "description": "Operaciones comparó las firmas con la cédula. Obligatorio (true) si el contrato o el pagaré están firmados."},
        "garantiasConstituidas": {"type": "boolean"},
        "tipoOperacion": {"type": "string", "enum": ["NUEVA", "NOVACION", "REFINANCIAMIENTO", "REESTRUCTURACION"]},
        "idCreditoOrigen": {"type": "integer"}, "pendientesGarantia": {"type": "string", "maxLength": 400},
        "montoEsperado": {"type": "number"}}},
    "Desembolso": {"type": "object", "required": ["idSolicitud"], "properties": {"idSolicitud": {"type": "integer"}}},
    "Pago": {"type": "object", "required": ["monto", "comprobante", "clave"], "properties": {
        "monto": {"type": "number"}, "comprobante": {"type": "string", "minLength": 3, "maxLength": 40},
        "clave": {"type": "string", "pattern": "^[A-Za-z0-9-]{16,64}$"}}},
    "Recaudo": {"type": "object", "required": ["monto", "comprobante"], "properties": {
        "monto": {"type": "number"}, "comprobante": {"type": "string", "minLength": 3, "maxLength": 40}}},
    "RechazoRecaudo": {"type": "object", "required": ["motivo"], "properties": {"motivo": {"type": "string", "minLength": 10, "maxLength": 300}}},
    "CambioContacto": {"type": "object", "properties": {
        "correo": {"type": "string", "maxLength": 120}, "celular": {"type": "string", "pattern": "^09\\d{8}$"},
        "motivo": {"type": "string", "minLength": 10, "maxLength": 300}}},
    "ConfirmacionContacto": {"type": "object", "required": ["idCambio", "codigo"], "properties": {
        "idCambio": {"type": "integer"}, "codigo": {"type": "string", "pattern": "^\\d{6}$"}}},
    "PagoMovil": {"type": "object", "properties": {"monto": {"type": "number"}, "segundoFactor": {"$ref": "#/components/schemas/SegundoFactor"}, "soloConfirmar": {
        "type": "boolean", "description": "Termina el cobro por confirmar de ese monto; nunca pide uno nuevo"}}},
    "AceptacionOferta": {"type": "object", "required": ["version"], "properties": {"version": {"type": "integer", "minimum": 1}, "segundoFactor": {"$ref": "#/components/schemas/SegundoFactor"}}},
    "Asignacion": {"type": "object", "required": ["idCredito"], "properties": {
        "idCredito": {"type": "integer"}, "idGestor": {"type": "integer"}, "idAlerta": {"type": "integer"},
        "fase": {"type": "string", "enum": ["PREVENTIVA", "TEMPRANA", "JUDICIAL"]}, "observacion": {"type": "string"}}},
    "Gestion": {"type": "object", "required": ["accion", "resultado"], "properties": {
        "accion": {"type": "string", "enum": ["LLAMADA", "MENSAJE", "VISITA", "NOTIFICACION", "ACUERDO_PAGO", "DEMANDA"]},
        "resultado": {"type": "string", "enum": ["CONTACTADO", "NO_CONTACTADO", "PROMESA_PAGO", "PAGO_REALIZADO", "RENUENTE"]},
        "fechaCompromiso": {"type": "string", "format": "date"}, "montoCompromiso": {"type": "number"}, "observacion": {"type": "string"}}},
}

# Respuestas que leen las pantallas: textos legales, derechos del titular, recaudos y cambio de contacto
ESQUEMAS.update({
    "TextoLegal": {"type": "object", "required": ["tipo", "version", "contenido", "huella", "publicado"], "properties": {
        "tipo": {"type": "string", "enum": ["AUTORIZACION", "AVISO"]}, "version": {"type": "string"},
        "contenido": {"type": "string", "description": "Párrafos separados por una línea en blanco"},
        "huella": {"type": "string"}, "publicado": {"type": "string"}}},
    "TipoPedido": {"type": "string", "enum": ["ACCESO", "RECTIFICACION", "ELIMINACION", "OPOSICION", "PORTABILIDAD", "IMPUGNACION"]},
    "PedidoTitular": {"type": "object", "required": ["idPedido", "tipo", "estado", "fechaPedido", "fechaLimite"], "properties": {
        "idPedido": {"type": "integer"}, "tipo": {"$ref": "#/components/schemas/TipoPedido"}, "idSolicitud": {"type": "integer"},
        "motivo": {"type": "string"}, "estado": {"type": "string", "enum": ["RECIBIDO", "RESUELTO"]},
        "fechaPedido": {"type": "string"}, "fechaLimite": {"type": "string"}, "canal": {"type": "string"},
        "resultado": {"type": "string", "enum": ["ACEPTADO", "NEGADO"]}, "respuesta": {"type": "string"}, "fechaRespuesta": {"type": "string"},
        "socio": {"type": "string"}, "agencia": {"type": "string"}, "diasRestantes": {"type": "integer"}}},
    "RecaudoRegistrado": {"type": "object", "required": ["idRecaudo", "idCredito", "monto", "comprobante", "estado"], "properties": {
        "idRecaudo": {"type": "integer"}, "idCredito": {"type": "integer"}, "monto": {"type": "number"}, "comprobante": {"type": "string"},
        "estado": {"type": "string", "enum": ["PROPUESTO", "CONFIRMADO", "RECHAZADO"]},
        "propuestoPor": {"type": "string"}, "fecha": {"type": "string"}, "motivo": {"type": "string"}}},
    "CambioContactoPedido": {"type": "object", "required": ["idCambio", "expira", "enviadoA"], "properties": {
        "idCambio": {"type": "integer"}, "expira": {"type": "string"}, "enviadoA": {"type": "string"}}},
})

rutas = {}
for m, r, t, s, roles, cuerpo, codigo, sd in E:
    op = {"tags": [t], "summary": s, "description": f"Roles: {roles}." + (f" Diagrama: {sd}." if sd else "")}
    params = [{"name": p, "in": "path", "required": True, "schema": {"type": "integer" if p.startswith("id") else "string"}}
              for p in [x.strip("{}") for x in r.split("/") if x.startswith("{")]] + CABECERAS.get((m, r), [])
    if params:
        op["parameters"] = params
    if roles == "público":
        op["security"] = []
    if cuerpo:
        tipo = "multipart/form-data" if cuerpo == "Documento" else "application/json"
        op["requestBody"] = {"required": cuerpo not in ("Derivacion", "Condiciones"), "content": {tipo: {"schema": {"$ref": f"#/components/schemas/{cuerpo}"}}}}
    respuestas = {codigo: {"description": "Correcto"} if codigo == "204" else {"description": "Correcto", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Objeto"}}}}}
    for c, d in (("401", "Sin sesión"), ("403", "Rol sin permiso"), ("409", "Estado no admite la acción"), ("422", "Regla de negocio")):
        if roles != "público" or c == "422":
            respuestas[c] = {"description": d, "content": {"application/problem+json": {"schema": {"$ref": "#/components/schemas/Error"}}}}
    for c, d in EXTRA.get((m, r), {}).items():
        respuestas[c] = {"description": d, "content": {"application/problem+json": {"schema": {"$ref": "#/components/schemas/Error"}}}}
    op["responses"] = respuestas
    rutas.setdefault(r, {})[m] = op

doc = {
    "openapi": "3.1.0",
    "info": {"title": "PJL Crédito · core-api", "version": "1.0.0",
             "description": "Contrato de los Web Services de core-api (SAD v2.1.0, §2 «Capa de Componentes Compartidos» y Tabla 7.3). "
                            "SD-03, CU-4.1, CU-6.1 y CU-6.3 no exponen endpoints: los dispara el evento DatosConsolidados o el programador. "
                            "Generado por scripts/generar_contratos.py; la prueba ContratoOpenApiTest verifica que cubre todos los endpoints."},
    "servers": [{"url": "/api/v1"}],
    "security": [{"jwt": []}],
    "paths": rutas,
    "components": {"securitySchemes": {"jwt": {"type": "http", "scheme": "bearer", "bearerFormat": "JWT (RS256)"}}, "schemas": ESQUEMAS},
}


ROLES = ["ASESOR", "ANALISTA", "RIESGO", "COMITE", "OPERACIONES", "JEFE_AGENCIA", "CARTERA", "COBRANZA", "CUMPLIMIENTO", "ADMIN", "SOCIO"]
ESTADOS = ["EN_PROCESO", "EN_COMITE", "APROBADA", "ACREDITANDO", "RECHAZADA", "BLOQUEADA", "DESEMBOLSADA", "DESISTIDA", "ANULADA", "SUSPENDIDA"]
ESQUEMAS["Rol"] = {"type": "string", "enum": ROLES}
ESQUEMAS["EstadoSolicitud"] = {"type": "string", "enum": ESTADOS}
ESQUEMAS["Dictamen"] = {"type": "string", "enum": ["APROBADO", "SUJETO_VERIFICACION", "RECHAZADO"]}

SIMPLE = re.compile(r"^[A-Za-z_][A-Za-z0-9_-]*$")


def escalar(v):
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        return str(v)
    return json.dumps(v, ensure_ascii=False)


def clave(k):
    return k if SIMPLE.match(k) and k not in ("true", "false", "null", "yes", "no", "on", "off") else json.dumps(k, ensure_ascii=False)


def emitir(v, n=0):
    sp, out = "  " * n, []
    if isinstance(v, dict):
        for k, x in v.items():
            if isinstance(x, (dict, list)) and x:
                out.append(f"{sp}{clave(k)}:")
                out += emitir(x, n + 1)
            else:
                out.append(f"{sp}{clave(k)}: " + ("{}" if x == {} else "[]" if x == [] else escalar(x)))
    else:
        for x in v:
            if isinstance(x, (dict, list)) and x:
                sub = emitir(x, n + 1)
                out.append(f"{sp}- " + sub[0].lstrip())
                out += sub[1:]
            else:
                out.append(f"{sp}- " + ("{}" if x == {} else "[]" if x == [] else escalar(x)))
    return out


def tipo_ts(e):
    if "$ref" in e:
        return e["$ref"].rsplit("/", 1)[1]
    if "enum" in e:
        return " | ".join(json.dumps(x) for x in e["enum"])
    t = e.get("type")
    if t == "array":
        return f"{tipo_ts(e['items'])}[]"
    if t == "object":
        return "Record<string, unknown>"
    return {"integer": "number", "number": "number", "boolean": "boolean"}.get(t, "Blob | File" if e.get("format") == "binary" else "string")


def generar_ts():
    l = ["// @pjl/shared-contracts: tipos del contrato de core-api (openapi-v1.yaml).",
         "// Generado por scripts/generar_contratos.py: no editar a mano.", ""]
    for nombre, e in ESQUEMAS.items():
        if nombre == "Objeto":
            l.append("export type Objeto = Record<string, unknown>;")
        elif e.get("type") == "object":
            req = set(e.get("required", []))
            l.append(f"export interface {nombre} {{")
            if nombre == "Error":
                l[-1] = "export interface ProblemaApi {"
            for k, p in e.get("properties", {}).items():
                l.append(f"  {k}{'' if k in req else '?'}: {tipo_ts(p)};")
            l.append("}")
        else:
            l.append(f"export type {nombre} = {tipo_ts(e)};")
    l.append("export type RolPersonal = Exclude<Rol, 'SOCIO'>;".replace("'", '"'))
    l.append("")
    l.append("/** Operaciones de core-api: método y ruta relativos a /api/v1. */")
    l.append("export const OPERACIONES = {")
    for m, r, t, s, roles, cuerpo, codigo, sd in E:
        l.append(f"  {json.dumps(m.upper() + ' ' + r)}: {json.dumps(s, ensure_ascii=False)},")
    l.append("} as const;")
    l.append("export type Operacion = keyof typeof OPERACIONES;")
    return "\n".join(l) + "\n"


ARCHIVOS = {
    RAIZ / "docs/openapi-v1.yaml":
        "# Contrato OpenAPI de core-api (SAD v7 §2 y §8). Generado por scripts/generar_contratos.py: no editar a mano.\n"
        + "\n".join(emitir(doc)) + "\n",
}
ts = generar_ts()
for destino in ("shared/contracts/src/index.ts", "web-trx/src/app/nucleo/contratos.ts", "app-socio/src/contratos.ts"):
    ARCHIVOS[RAIZ / destino] = ts if destino.startswith("shared/") else ts.replace(
        "// @pjl/shared-contracts:", "// Copia de @pjl/shared-contracts (shared/contracts):", 1)



def generar_api_manager():
    """[Objetivo] API Manager: configuración declarativa (formato Kong 3.x, DB-less) derivada de las mismas operaciones.

    Una ruta por operación (método + ruta exacta), solo bajo /api/v1: /actuator, /sim y /v3 no se publican. Políticas:
    X-Correlation-Id, tamaño máximo igual al de los documentos en core-api (12 MB; core-api limita a 64 KB el resto de los cuerpos), límite de peticiones por tipo de acceso y cabeceras
    de seguridad. La autorización por rol sigue en core-api (@PreAuthorize y la regla de URL): los roles van en las
    etiquetas para que el API Manager institucional los use si aplica su propia autorización.
    Los límites de peticiones son valores iniciales de UAT, no institucionales (17-requisitos-institucionales-pendientes).
    """
    limites = {"publico": 30, "socio": 120, "personal": 600, "autenticado": 600}
    # Operaciones que cuestan más: identidad, envío, documentos, textos y pedidos del titular
    costosas = re.compile(r"/(kyc|envio|documentos)$|^/textos/|^/(movil/)?pedidos|^/movil/datos$")
    l = ["# [Objetivo] API Manager · configuración declarativa Kong 3.x (DB-less), una de las implementaciones posibles.",
         "# Generado por scripts/generar_contratos.py desde las mismas operaciones del OpenAPI: no editar a mano.",
         "# Verificación: python3 -I tests/iac/validar_api_manager.py [--kong] (kong config parse y prueba en vivo).",
         '_format_version: "3.0"',
         "services:",
         "  - name: core-api",
         "    url: http://core-api:8080",
         "    connect_timeout: 5000",
         "    read_timeout: 60000",
         "    write_timeout: 60000",
         "    retries: 0          # sin reintentos en el gateway: los POST (acreditación, débito) no se repiten",
         "    routes:"]
    vistos = set()
    for m, r, t, s, roles, cuerpo, codigo, sd in E:
        acceso = "publico" if roles == "público" else "socio" if roles == "SOCIO" else "autenticado" if roles == "autenticado" else "personal"
        base = (m + "-" + re.sub(r"[{}]", "", r).strip("/").replace("/", "-")).lower()
        nombre = base
        while nombre in vistos:
            nombre += "-x"
        vistos.add(nombre)
        ruta = "/api/v1" + re.sub(r"\{[^}]+\}", "[^/]+", r)
        l += [f"      - name: {nombre}",
              f"        methods: [{m.upper()}]",
              f'        paths: ["~{ruta}$"]',
              "        strip_path: false",
              "        preserve_host: true",
              "        protocols: [https]",
              f"        tags: [acceso-{acceso}, {', '.join('rol-' + x.strip() for x in roles.split(',')) if acceso in ('personal', 'autenticado') else 'rol-' + ('SOCIO' if acceso == 'socio' else 'publico')}]",
              "        plugins:",
              "          - name: rate-limiting",
              f"            config: {{ minute: {min(limites[acceso], 60) if costosas.search(r) else limites[acceso]}, policy: local, limit_by: ip, fault_tolerant: true }}"]
    l += ["plugins:",
          "  - name: correlation-id",
          "    config: { header_name: X-Correlation-Id, generator: uuid, echo_downstream: true }",
          "  - name: request-size-limiting",
          "    config: { allowed_payload_size: 12, size_unit: megabytes, require_content_length: false }",
          "  - name: response-transformer",
          "    config:",
          "      add:",
          "        headers:",
          '          - "Strict-Transport-Security: max-age=31536000; includeSubDomains"',
          '          - "X-Content-Type-Options: nosniff"',
          "      remove:",
          "        headers: [Server, X-Powered-By]",
          ""]
    return "\n".join(l)


import re  # noqa: E402  (usado por generar_api_manager)
ARCHIVOS[RAIZ / "iac/api-manager/kong.yaml"] = generar_api_manager()

cambiados = []
for ruta, texto in ARCHIVOS.items():
    actual = ruta.read_text(encoding="utf-8") if ruta.exists() else None
    if actual != texto:
        cambiados.append(ruta.relative_to(RAIZ).as_posix())
        if not VERIFICAR:
            ruta.parent.mkdir(parents=True, exist_ok=True)
            ruta.write_text(texto, encoding="utf-8", newline="\n")
if VERIFICAR and cambiados:
    print("Contratos desactualizados; ejecuta python3 scripts/generar_contratos.py:", *cambiados, sep="\n  ")
    sys.exit(1)
print(f"{len(E)} operaciones · {len(ESQUEMAS)} esquemas · " + (", ".join(cambiados) if cambiados else "sin cambios"))

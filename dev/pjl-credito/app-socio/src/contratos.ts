// Copia de @pjl/shared-contracts (shared/contracts): tipos del contrato de core-api (openapi-v1.yaml).
// Generado por scripts/generar_contratos.py: no editar a mano.

export type Objeto = Record<string, unknown>;
export interface ProblemaApi {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  codigo?: string;
}
export interface Login {
  usuario: string;
  clave: string;
  app?: "web" | "movil";
}
export interface Alias {
  alias: string;
  claveActual: string;
}
export interface OperacionSegundoFactor {
  operacion: "PAGO" | "ACEPTACION";
  referencia: number;
  monto: number;
}
export interface SegundoFactor {
  idReto: string;
  asercion: Record<string, unknown>;
}
export interface ClaveActual {
  clave: string;
}
export interface CambioClave {
  claveActual: string;
  claveNueva: string;
}
export interface Solicitud {
  cedula: string;
  idSocio?: number;
  idProducto: number;
  monto: number;
  plazoMeses: number;
  destino: string;
  autorizacion?: Objeto;
  socio?: Objeto;
  actividades?: Objeto[];
  situacion?: Objeto;
}
export interface Documento {
  tipo: "CEDULA" | "ROL_PAGOS" | "DECLARACION_SRI" | "RUC_RISE" | "PLANILLA_SERVICIO" | "RESPALDO_GARANTIA" | "CONTRATO" | "PAGARE" | "OTRO";
  archivo: Blob | File;
  garantia?: "A11" | "A12" | "A13";
  valorGarantia?: number;
}
export interface RevisionDocumento {
  resultado: "VALIDADO" | "RECHAZADO";
  observacion?: string;
}
export interface Desistimiento {
  estado: "DESISTIDA";
  motivo?: string;
}
export interface Derivacion {
  motivo?: string;
}
export interface ReenvioMensaje {
  motivo: string;
}
export interface DesbloqueoKyc {
  motivo: string;
}
export interface RevisionCumplimiento {
  resultado: "DESCARTADA" | "CONFIRMADA";
  motivo: string;
}
export interface CorreccionFechaNacimiento {
  motivo: string;
}
export interface ParametroVersion {
  valor: number;
  origen: "OFICIAL" | "SINTETICO_UAT";
  idProducto?: number;
  documentoRespaldo?: string;
  vigenteDesde?: string;
  vigenteHasta?: string;
  motivo?: string;
}
export interface ParametroDecision {
  decision: "APROBAR" | "RECHAZAR";
  motivo?: string;
}
export interface FirmaAutorizacion {
  acepta: boolean;
  versionTexto: string;
  huellaTexto: string;
}
export interface RevocacionAgencia {
  respaldo: string;
}
export interface PedidoNuevo {
  tipo: "ACCESO" | "RECTIFICACION" | "ELIMINACION" | "OPOSICION" | "PORTABILIDAD" | "IMPUGNACION";
  idSolicitud?: number;
  motivo?: string;
}
export interface PedidoTitularAgencia {
  idSocio: number;
  tipo: "ACCESO" | "RECTIFICACION" | "ELIMINACION" | "OPOSICION" | "PORTABILIDAD" | "IMPUGNACION";
  idSolicitud?: number;
  motivo?: string;
  respaldo: string;
}
export interface RespuestaPedido {
  resultado: "ACEPTADO" | "NEGADO";
  respuesta: string;
}
export interface Fallo {
  dictamen: "APROBADO" | "RECHAZADO";
  motivo: string;
  acta: string;
  votosFavor: number;
  votosContra: number;
  montoAprobado?: number;
  plazo?: number;
}
export interface Condiciones {
  montoAprobado?: number;
  plazoMeses?: number;
  tipoGarantia?: "SOBRE_FIRMAS" | "GARANTE_PERSONAL" | "HIPOTECARIA" | "PRENDARIA" | "AHORRO_ENCAJE";
  detalleGarantia?: string;
}
export interface Formalizacion {
  idSolicitud: number;
  version: number;
  contratoFirmado?: boolean;
  pagareFirmado?: boolean;
  firmasValidadas?: boolean;
  garantiasConstituidas?: boolean;
  tipoOperacion?: "NUEVA" | "NOVACION" | "REFINANCIAMIENTO" | "REESTRUCTURACION";
  idCreditoOrigen?: number;
  pendientesGarantia?: string;
  montoEsperado?: number;
}
export interface Desembolso {
  idSolicitud: number;
}
export interface Pago {
  monto: number;
  comprobante: string;
  clave: string;
}
export interface Recaudo {
  monto: number;
  comprobante: string;
}
export interface RechazoRecaudo {
  motivo: string;
}
export interface CambioContacto {
  correo?: string;
  celular?: string;
  motivo?: string;
}
export interface ConfirmacionContacto {
  idCambio: number;
  codigo: string;
}
export interface PagoMovil {
  monto?: number;
  segundoFactor?: SegundoFactor;
  soloConfirmar?: boolean;
}
export interface AceptacionOferta {
  version: number;
  segundoFactor?: SegundoFactor;
}
export interface Asignacion {
  idCredito: number;
  idGestor?: number;
  idAlerta?: number;
  fase?: "PREVENTIVA" | "TEMPRANA" | "JUDICIAL";
  observacion?: string;
}
export interface Gestion {
  accion: "LLAMADA" | "MENSAJE" | "VISITA" | "NOTIFICACION" | "ACUERDO_PAGO" | "DEMANDA";
  resultado: "CONTACTADO" | "NO_CONTACTADO" | "PROMESA_PAGO" | "PAGO_REALIZADO" | "RENUENTE";
  fechaCompromiso?: string;
  montoCompromiso?: number;
  observacion?: string;
}
export interface TextoLegal {
  tipo: "AUTORIZACION" | "AVISO";
  version: string;
  contenido: string;
  huella: string;
  publicado: string;
}
export type TipoPedido = "ACCESO" | "RECTIFICACION" | "ELIMINACION" | "OPOSICION" | "PORTABILIDAD" | "IMPUGNACION";
export interface PedidoTitular {
  idPedido: number;
  tipo: TipoPedido;
  idSolicitud?: number;
  motivo?: string;
  estado: "RECIBIDO" | "RESUELTO";
  fechaPedido: string;
  fechaLimite: string;
  canal?: string;
  resultado?: "ACEPTADO" | "NEGADO";
  respuesta?: string;
  fechaRespuesta?: string;
  socio?: string;
  agencia?: string;
  diasRestantes?: number;
}
export interface RecaudoRegistrado {
  idRecaudo: number;
  idCredito: number;
  monto: number;
  comprobante: string;
  estado: "PROPUESTO" | "CONFIRMADO" | "RECHAZADO";
  propuestoPor?: string;
  fecha?: string;
  motivo?: string;
}
export interface CambioContactoPedido {
  idCambio: number;
  expira: string;
  enviadoA: string;
}
export type Rol = "ASESOR" | "ANALISTA" | "RIESGO" | "COMITE" | "OPERACIONES" | "JEFE_AGENCIA" | "CARTERA" | "COBRANZA" | "CUMPLIMIENTO" | "ADMIN" | "SOCIO";
export type EstadoSolicitud = "EN_PROCESO" | "EN_COMITE" | "APROBADA" | "ACREDITANDO" | "RECHAZADA" | "BLOQUEADA" | "DESEMBOLSADA" | "DESISTIDA" | "ANULADA" | "SUSPENDIDA";
export type Dictamen = "APROBADO" | "SUJETO_VERIFICACION" | "RECHAZADO";
export type RolPersonal = Exclude<Rol, "SOCIO">;

/** Operaciones de core-api: método y ruta relativos a /api/v1. */
export const OPERACIONES = {
  "POST /auth/login": "Ingreso: devuelve un JWT RS256",
  "POST /auth/renovar": "Alarga la sesión en uso con un token nuevo, hasta la duración máxima desde el ingreso",
  "POST /auth/salir": "Cierra en el servidor todas las sesiones de la cuenta, también en otros dispositivos",
  "GET /auth/yo": "Datos de la sesión, con el ingreso anterior y la fecha en que vence la clave",
  "POST /auth/clave": "Cambia la clave propia, cierra las demás sesiones y devuelve el token que sigue. Con la clave vencida, las demás rutas responden 403 CLAVE_VENCIDA",
  "GET /auth/demo": "Cuentas de demostración (perfil simulador)",
  "POST /auth/recuperar": "Pide el enlace para crear una clave nueva",
  "POST /auth/recuperar/verificar": "Comprueba el enlace",
  "POST /auth/recuperar/restablecer": "Guarda la clave nueva",
  "POST /auth/recuperar/desbloquear": "Quita el bloqueo del ingreso con el enlace del aviso",
  "GET /auth/biometria/credenciales": "Lista las credenciales WebAuthn/FIDO2 del socio (sin plantillas biométricas, ADR 0009)",
  "DELETE /auth/biometria/credenciales/{id}": "Da de baja una credencial WebAuthn/FIDO2 propia del socio, que confirma su clave actual",
  "POST /auth/biometria/registro/opciones": "Genera challenge WebAuthn/FIDO2 persistido en Oracle para enrolar biometría local",
  "POST /auth/biometria/registro/verificar": "Registra la clave pública SPKI del dispositivo en tb_credencial_webauthn (Art. 25 LOPDP)",
  "POST /auth/biometria/verificar/opciones": "Genera challenge WebAuthn/FIDO2 para login biométrico o confirmación LOPDP",
  "POST /auth/biometria/verificar/validar": "Valida firma criptográfica WebAuthn/FIDO2; emite JWT RS256 (LOGIN) o marca LOPDP verificado",
  "POST /auth/biometria/transaccion/opciones": "Reto WebAuthn de un solo uso, ligado a un pago o a la aceptación de una oferta por ese monto",
  "GET /info/productos": "Productos publicados en la nube privada",
  "GET /info/agencias": "Agencias",
  "GET /info/avisos": "Avisos",
  "POST /info/simulacion": "Simulador de cuota",
  "GET /textos/{tipo}": "Texto publicado con su versión y huella: AUTORIZACION o AVISO",
  "POST /socios/{id}/consentimiento/revocacion": "Revoca en la agencia todas las autorizaciones vigentes del socio y suspende sus solicitudes en trámite",
  "GET /pedidos-titular": "Pedidos del titular (?estado=RECIBIDO o RESUELTO): Cumplimiento, todos; el jefe, los de su agencia; el comité, las impugnaciones",
  "POST /pedidos-titular": "Registra en la agencia un pedido firmado por el socio",
  "PUT /pedidos-titular/{id}/respuesta": "Responde con motivo: aceptar elimina los expedientes sin crédito o lleva la impugnación al comité",
  "GET /panel": "Indicadores, KPI por etapa y alertas (las listas con nombres van vacías para los roles que no leen expedientes o cartera)",
  "GET /catalogos/etapas": "Etapas y subetapas del Value Stream",
  "GET /catalogos/productos": "Tarifario vigente",
  "GET /core/socios/{cedula}": "Prellenado: core bancario, ficha y LOPDP",
  "GET /solicitudes": "Bandeja de solicitudes",
  "POST /solicitudes": "CU-1.1 Recepción de solicitud. El correo y el celular de un socio que ya existe no cambian aquí",
  "GET /solicitudes/{id}": "Expediente completo",
  "PATCH /solicitudes/{id}": "[cliente rechaza] Marca la solicitud como DESISTIDA",
  "POST /solicitudes/{id}/kyc": "CU-1.2 KYC: cédula y código dactilar (10 caracteres) contra Registro Civil y listas PLA/FT; 422 si queda bloqueada (ADR 0009)",
  "POST /solicitudes/{id}/kyc/desbloqueo": "CU-1.2 El Jefe de Agencia autoriza nuevos intentos de código dactilar, con motivo (complementario a la Tabla 7.3)",
  "PUT /solicitudes/{id}/cumplimiento": "CU-1.2 Cumplimiento descarta o confirma una coincidencia en listas, con motivo; no la resuelve quien hizo el KYC",
  "PUT /solicitudes/{id}/fecha-nacimiento": "CU-1.2 Corrige la fecha de nacimiento con la del Registro Civil mientras no haya identidad aprobada",
  "POST /solicitudes/{id}/documentos": "CU-1.3 Recolección documental (multipart: tipo, archivo; con RESPALDO_GARANTIA, garantía y valor)",
  "GET /solicitudes/{id}/documentos/{idDocumento}/archivo": "Descarga un documento del expediente digital",
  "PUT /solicitudes/{id}/documentos/{idDocumento}/revision": "CU-1.3 Valida o rechaza un documento; lo hace una persona distinta de quien lo cargó",
  "POST /socios/{id}/contacto": "Pide cambiar el correo o el celular del socio: envía un código a su correo actual; sin correo registrado, solo el Jefe de Agencia, con motivo",
  "POST /socios/{id}/contacto/confirmacion": "Aplica el cambio de contacto con el código que recibió el socio",
  "POST /solicitudes/{id}/datos-internos": "CU-2.1 Validar datos internos (core)",
  "POST /solicitudes/{id}/datos-externos": "CU-2.2 y CU-2.3: re-verifica LOPDP, buró y SB/SEPS en paralelo, consolida; publica DatosConsolidados (SD-03 y CU-4.1 tras el commit, en segundo plano: el dictamen se lee en el expediente)",
  "POST /decisiones/{id}/comite": "CU-4.2 Deriva el caso al comité",
  "PUT /decisiones/{id}/comite/fallo": "CU-4.2 Fallo del comité",
  "PUT /decisiones/{id}/condiciones": "CU-4.3 Define tasa, plazo, cupo y garantías; la oferta informa el seguro de desgravamen",
  "POST /formalizaciones/validar": "CU-5.1 Validar expediente: aprobación, ficha del core y declaraciones PEPS",
  "POST /formalizaciones": "CU-5.2 [cliente acepta] Instrumentar y firmar según el tipo de operación",
  "POST /desembolsos": "CU-5.3 Desembolsa el Monto Esperado (débito de desgravamen) y genera la tabla de amortización",
  "PUT /desembolsos/{id}/legalizacion": "CU-5.3 El Jefe de Agencia legaliza y carga el pagaré (complementario a la Tabla 7.3)",
  "GET /cartera": "CU-6.1 Cartera activa (LST_CARTERA_ACTIVA)",
  "GET /cartera/{id}": "Detalle del crédito",
  "POST /cartera/{id}/pagos": "Pago en ventanilla con su comprobante; repetir la clave devuelve el mismo pago",
  "POST /cartera/{id}/recaudos": "CU-6.2 El gestor propone lo que recaudó en un caso asignado; no cambia el crédito hasta que se confirme",
  "GET /recaudos": "Recaudos por estado (PROPUESTO, CONFIRMADO o RECHAZADO); COBRANZA solo ve los suyos",
  "POST /recaudos/{id}/confirmacion": "Confirma el recaudo y registra el pago; no lo hace quien lo propuso",
  "POST /recaudos/{id}/rechazo": "Rechaza el recaudo, con motivo; no lo hace quien lo propuso",
  "POST /cobranzas": "CU-6.2 Asigna el caso a un gestor",
  "PUT /cobranzas/{id}": "CU-6.2 El gestor ejecuta la gestión",
  "GET /cobranzas/gestores": "Gestores de cobranza activos",
  "GET /cobranzas/visitas": "CU-6.2 Deudores con más de 90 días (LST_MORA_4M)",
  "GET /alertas": "Alertas tempranas abiertas",
  "POST /alertas/{id}/atencion": "Marca una alerta como atendida",
  "GET /provisiones": "CU-6.3 Provisiones del período",
  "GET /reportes/diarios": "CU-6.3 Reportes diarios de gestión y pérdida esperada (los genera el programador)",
  "GET /reportes/diarios/{fecha}": "CU-6.3 Reporte del día de cierre (AAAA-MM-DD)",
  "GET /reportes/nanocredito/backtesting": "Backtesting del Nanocrédito por nivel: PD y pérdida esperadas frente a las reales",
  "GET /operaciones-core": "Acreditaciones y débitos pedidos al core sin resultado confirmado (ABIERTA o POR_CONFIRMAR); la cuenta, solo sus 4 últimos dígitos",
  "GET /mensajes-salida": "Mensajes hacia el ESB por estado (por defecto FALLIDO), sin su carga",
  "POST /mensajes-salida/{id}/reenvio": "Devuelve a la cola un mensaje FALLIDO, con motivo auditado",
  "GET /parametros": "Definiciones, valor vigente, origen (OFICIAL / SINTETICO_UAT) e historial",
  "POST /parametros/{codigo}/versiones": "Propone una versión (sin efecto hasta su aprobación)",
  "PUT /parametros/versiones/{id}/aprobacion": "Aprueba o rechaza un alta o un retiro propuestos; quien propone no aprueba (doble control) y nada rige hacia atrás",
  "PUT /parametros/versiones/{id}/retiro": "Propone retirar una versión vigente, que sigue rigiendo hasta que otra persona apruebe el retiro",
  "GET /movil/inicio": "Inicio del socio; si los avisos fallan, responde igual con avisosDisponibles en false",
  "GET /movil/solicitudes": "Solicitudes del socio",
  "GET /movil/solicitudes/{id}": "Detalle de una solicitud propia",
  "POST /movil/solicitudes": "CU-1.1 Solicitud desde la app, con la firma LOPDP",
  "PATCH /movil/solicitudes/{id}": "[cliente rechaza] El socio desiste",
  "POST /movil/solicitudes/{id}/kyc": "CU-1.2 KYC desde la app (cédula + código dactilar contra Registro Civil)",
  "POST /movil/solicitudes/{id}/documentos": "CU-1.3 Documentos desde la app",
  "POST /movil/solicitudes/{id}/envio": "Envía la solicitud: SD-02; SD-03 y CU-4.1 siguen en segundo plano y el dictamen se lee en el detalle",
  "POST /movil/solicitudes/{id}/aceptacion": "El socio acepta la oferta",
  "GET /movil/creditos/{id}": "Crédito del socio; pagoPorConfirmar trae el monto y el estado del cobro sin confirmar, o null",
  "POST /movil/creditos/{id}/pagos": "Pago desde la app (débito en el core)",
  "PUT /movil/alias": "Elige el nombre con el que ingresa el socio; la cédula deja de servir para entrar",
  "GET /movil/avisos": "Avisos de ingresos, pagos, desembolsos y cambios de clave o de contacto del socio",
  "PUT /movil/avisos/leidos": "Marca como leídos los avisos del socio",
  "POST /movil/contacto": "Pide cambiar el correo o el celular propios: envía un código al correo actual",
  "POST /movil/contacto/confirmacion": "Aplica el cambio de contacto con el código recibido",
  "GET /movil/consentimientos": "Autorizaciones LOPDP",
  "POST /movil/consentimientos": "Firma la autorización LOPDP que el socio leyó",
  "POST /movil/consentimientos/{id}/revocacion": "Revoca todas las autorizaciones vigentes y suspende las solicitudes en trámite",
  "GET /movil/pedidos": "Pedidos LOPDP del socio, con su respuesta",
  "POST /movil/pedidos": "Pide acceso, rectificación, eliminación, oposición, portabilidad o la revisión de un rechazo; vence a los 15 días",
  "GET /movil/pedidos/{id}": "Un pedido propio",
  "GET /movil/datos": "Copia de los datos del socio (acceso y portabilidad)",
} as const;
export type Operacion = keyof typeof OPERACIONES;

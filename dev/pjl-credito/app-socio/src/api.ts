/** Cliente de core-api para la app del socio. La sesión vive solo en esta pestaña (sessionStorage). */
import type { Dictamen, EstadoSolicitud } from './contratos';
const BASE = '/api/v1';
const CLAVE = 'pjl.movil.sesion';
const ACTIVIDAD = 'pjl.movil.actividad';

export interface Usuario {
  usuario: string;
  nombre: string;
  rol: 'SOCIO';
  agencia: string;
  idSocio: number;
}
interface Sesion {
  token: string;
  usuario: Usuario;
  expira: number;
  /** Vida del token en ms: con ella se decide cuándo renovarlo. Sin ella no se renueva. */
  dura?: number;
  /** La clave venció: el servidor solo deja ver la sesión, cambiarla y salir. */
  debeCambiarClave?: boolean;
}

export class ErrorApi extends Error {
  constructor(
    mensaje: string,
    readonly estado: number,
    readonly codigo?: string,
  ) {
    super(mensaje);
  }
}

export function leerSesion(): Sesion | null {
  try {
    const s = JSON.parse(sessionStorage.getItem(CLAVE) ?? 'null') as Sesion | null;
    return s && s.expira > Date.now() ? s : null;
  } catch {
    return null;
  }
}

export function guardarSesion(
  token: string,
  usuario: Usuario,
  expiraEnSeg: number,
  debeCambiarClave = false,
): void {
  const dura = expiraEnSeg * 1000;
  anotarActividad(Date.now());
  escribir({ token, usuario, expira: Date.now() + dura, dura, debeCambiarClave });
}

/** Aviso a la navegación (ver GuardiaSesion) de que el servidor exige cambiar la clave. */
export const CLAVE_VENCIDA = 'pjl:clave-vencida';

function exigirCambioDeClave(): void {
  const s = leerSesion();
  if (s) escribir({ ...s, debeCambiarClave: true });
}

/** Último uso de la app por la persona (ver GuardiaSesion). */
export function anotarActividad(momento: number): void {
  try {
    sessionStorage.setItem(ACTIVIDAD, String(momento));
  } catch {
    /* sin almacenamiento */
  }
}
export function ultimaActividad(): number | null {
  try {
    return Number(sessionStorage.getItem(ACTIVIDAD)) || null;
  } catch {
    return null;
  }
}

/** Cambia el token por el renovado, si la sesión sigue siendo la misma. */
export function renovarSesion(anterior: string, token: string, expiraEnSeg: number): void {
  const s = leerSesion();
  if (s?.token !== anterior) return;
  const expira = Date.now() + expiraEnSeg * 1000;
  // Cerca de la duración máxima el servidor ya no la alarga: se deja de pedir
  escribir({
    ...s,
    token,
    expira,
    dura: expira - s.expira > 30_000 ? expiraEnSeg * 1000 : undefined,
  });
}

function escribir(s: Sesion): void {
  try {
    sessionStorage.setItem(CLAVE, JSON.stringify(s));
  } catch {
    /* sin almacenamiento */
  }
}

export function cerrarSesion(): void {
  try {
    sessionStorage.removeItem(CLAVE);
    sessionStorage.removeItem(ACTIVIDAD);
  } catch {
    /* sin almacenamiento */
  }
}

/** Cierra la sesión también en el servidor: el token deja de valer aunque alguien lo haya copiado. */
export function terminarSesion(): void {
  const s = leerSesion();
  cerrarSesion();
  if (!s) return;
  void fetch(`${BASE}/auth/salir`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${s.token}` },
    keepalive: true,
  }).catch(() => undefined); // sin red, el token vence solo
}

let envios = 0;
/** Envíos (todo menos consultas) que aún no responden. */
export const enviosEnCurso = () => envios;

export async function api<T>(
  ruta: string,
  opciones: {
    metodo?: string;
    cuerpo?: unknown;
    formulario?: FormData;
    cabeceras?: Record<string, string>;
  } = {},
): Promise<T> {
  const sesion = leerSesion();
  const cabeceras: Record<string, string> = { ...opciones.cabeceras };
  if (sesion) cabeceras.Authorization = `Bearer ${sesion.token}`;
  if (opciones.cuerpo !== undefined) cabeceras['Content-Type'] = 'application/json';
  const metodo =
    opciones.metodo ?? (opciones.cuerpo !== undefined || opciones.formulario ? 'POST' : 'GET');
  const envio = metodo !== 'GET';
  if (envio) envios++;
  let r: Response;
  try {
    r = await fetch(BASE + ruta, {
      method: metodo,
      headers: cabeceras,
      body:
        opciones.formulario ??
        (opciones.cuerpo !== undefined ? JSON.stringify(opciones.cuerpo) : undefined),
    });
  } catch {
    throw new ErrorApi('Sin conexión. Revisa tu internet e intenta de nuevo.', 0);
  } finally {
    if (envio) envios--;
  }
  if (!r.ok) {
    let detalle: { detail?: string; mensaje?: string; codigo?: string } | null = null;
    try {
      detalle = await r.json();
    } catch {
      /* respuesta sin cuerpo */
    }
    // NO_AUTORIZADO: el servidor no aceptó la clave o la huella que se acaba de dar; la sesión no ha vencido
    if (r.status === 401 && ruta !== '/auth/login' && detalle?.codigo !== 'NO_AUTORIZADO') {
      cerrarSesion();
      window.location.assign('/ingreso?vencida=1');
    }
    // Venció con la sesión abierta o tras ingresar con huella: solo queda cambiarla
    if (r.status === 403 && detalle?.codigo === 'CLAVE_VENCIDA') {
      exigirCambioDeClave();
      window.dispatchEvent(new Event(CLAVE_VENCIDA));
    }
    throw new ErrorApi(
      detalle?.detail ??
        detalle?.mensaje ??
        (r.status === 429
          ? demasiados(r.headers.get('Retry-After'))
          : `El servidor respondió ${r.status}.`),
      r.status,
      detalle?.codigo,
    );
  }
  return (r.status === 204 ? undefined : await r.json()) as T;
}

/** Texto de un 429 sin detalle; `Retry-After` llega en segundos. */
function demasiados(espera: string | null): string {
  const minutos = Math.ceil(Number(espera) / 60);
  const cuanto = minutos > 1 ? `${minutos} minutos` : 'un minuto';
  return `Hiciste demasiados intentos seguidos. Espera ${cuanto} y vuelve a intentar.`;
}

export function mensaje(e: unknown): string {
  return e instanceof Error ? e.message : 'Ocurrió un error inesperado.';
}

// ---------------------------------------------------------------- tipos de la API
export interface Cuenta {
  numero: string;
  tipo: string;
  nombre: string;
  saldo: number;
  estado?: string;
}
/** Cuenta de la que se puede pagar: el servidor aplica la misma regla. */
export const esAhorroActivo = (c: Cuenta) =>
  c.tipo === 'AHORRO_VISTA' && (c.estado ?? 'ACTIVA') === 'ACTIVA';
export interface Credito {
  idCredito: number;
  numeroOperacion: string;
  producto: string;
  monto: number;
  plazoMeses: number;
  tasaNominal: number;
  cuotaMensual: number;
  saldoCapital: number;
  diasMora: number;
  estado: string;
  cuotasPagadas: number;
  proximoVencimiento: string | null;
  proximaCuota: number | null;
  montoVencido: number;
  fechaDesembolso: string;
  idSolicitud: number;
}
export interface SolicitudResumen {
  idSolicitud: number;
  numero: string;
  producto: string;
  montoSolicitado: number;
  plazoMeses: number;
  idEtapa: number;
  etapa: string;
  idSubetapa: string;
  subetapa: string;
  estado: EstadoSolicitud;
  dictamen: Dictamen | null;
  fechaSolicitud: string;
  montoAprobado: number | null;
  cuotaMensual: number | null;
  /** Fue rechazada por la evaluación automática y aún no se ha revisado. */
  impugnable?: boolean;
}
/** Datos de la sesión según el servidor (GET /auth/yo). */
export interface SesionYo {
  ingresoAnterior?: string | null;
  claveVence?: string | null;
  /** Usuario propio; sin él se ingresa con la cédula. */
  alias?: string | null;
}
/** Aviso de un movimiento de la cuenta del socio (GET /movil/avisos). */
export interface AvisoSocio {
  idAviso: number;
  tipo: 'INGRESO' | 'PAGO' | 'DESEMBOLSO' | 'CLAVE' | 'CONTACTO' | 'AUTORIZACION' | 'PEDIDO';
  resultado: 'REALIZADO' | 'RECHAZADO' | 'POR_CONFIRMAR';
  referencia: string;
  monto: number | null;
  ocurrido: string;
  leido: boolean;
}
export interface Aviso {
  id: string;
  tipo: string;
  titulo: string;
  texto: string;
}
/** Autorización LOPDP. El método lo registra el servidor; las más antiguas no lo tienen. */
export interface Autorizacion {
  idConsentimiento: number;
  versionTexto: string;
  fechaOtorgamiento: string;
  vigenteHasta: string;
  verificadoBiometria: boolean;
  metodoVerificacion: string | null;
}
export interface Inicio {
  socio: {
    nombres: string;
    apellidos: string;
    numeroSocio: string;
    agencia: string;
    celular: string;
    correo: string;
  };
  cuentas: Cuenta[];
  creditos: Credito[];
  solicitudes: SolicitudResumen[];
  consentimiento: Autorizacion | null;
  avisos: Aviso[];
  /** `false` si el servidor no pudo leer los avisos: la lista vacía no significa que no haya. */
  avisosDisponibles?: boolean;
}
export interface Producto {
  id: number;
  codigo: string;
  segmento: string;
  subsegmento: string;
  nombre: string;
  descripcion: string;
  montoMinimo: number;
  montoMaximo: number;
  plazoMaximoMeses: number;
  tasaReferencial: number;
  tasaConAportacion: number | null;
  requisitos: string[];
  beneficios: string[];
  rangoVentas: string | null;
}
export interface Simulacion {
  producto: string;
  tasaNominal: number;
  tasaEfectiva: number;
  monto: number;
  plazoMeses: number;
  cuota: number;
  totalIntereses: number;
  totalPagar: number;
  nota: string;
}

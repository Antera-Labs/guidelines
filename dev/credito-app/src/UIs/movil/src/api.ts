/** Cliente de core-api para la app del socio. La sesión vive solo en esta pestaña (sessionStorage). */
import type { components } from './openapi.generated';

const BASE = '/api/v1';
const CLAVE = 'credito.movil.sesion';

export interface Usuario {
  usuario: string;
  nombre: string;
  rol: 'SOCIO';
  agencia: string;
  idSocio: number;
}
interface Sesion {
  token: string;
  refreshToken: string;
  usuario: Usuario;
  expira: number;
}
export type RespuestaSesion = Omit<components['schemas']['SesionDto'], 'usuario'> & {
  usuario: Usuario;
};
let renovacion: Promise<string | null> | null = null;
let versionSesion = 0;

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
    return s && (s.refreshToken || s.expira > Date.now()) ? s : null;
  } catch {
    return null;
  }
}

export function guardarSesion(respuesta: RespuestaSesion): void {
  versionSesion++;
  renovacion = null;
  guardar(respuesta);
}

function guardar({ token, refreshToken, usuario, expiraEn }: RespuestaSesion): void {
  try {
    sessionStorage.setItem(
      CLAVE,
      JSON.stringify({ token, refreshToken, usuario, expira: Date.now() + expiraEn * 1000 }),
    );
  } catch {
    /* sin almacenamiento */
  }
}

export function cerrarSesion(): void {
  const refresh = leerSesion()?.refreshToken;
  limpiarSesion();
  if (refresh) void enviarSesion('cerrar', refresh).catch(() => {});
}

function limpiarSesion(): void {
  versionSesion++;
  renovacion = null;
  try {
    sessionStorage.removeItem(CLAVE);
  } catch {
    /* sin almacenamiento */
  }
}

function enviarSesion(accion: 'cerrar' | 'renovar', refreshToken: string): Promise<Response> {
  return fetch(BASE + '/auth/' + accion, {
    method: 'POST',
    keepalive: accion === 'cerrar',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken }),
  });
}

function renovar(tokenAnterior: string): Promise<string | null> {
  const actual = leerSesion();
  if (!actual?.refreshToken) return Promise.resolve(null);
  if (actual.token !== tokenAnterior && actual.expira > Date.now())
    return Promise.resolve(actual.token);
  if (!renovacion) {
    const pendiente = enviarSesion('renovar', actual.refreshToken)
      .then(async (respuesta) => {
        if (respuesta.status === 401) return null;
        if (!respuesta.ok) throw new ErrorApi('No se pudo renovar la sesión.', respuesta.status);
        const nueva = (await respuesta.json()) as RespuestaSesion;
        if (leerSesion()?.refreshToken !== actual.refreshToken) return null;
        guardar(nueva);
        return nueva.token;
      })
      .finally(() => {
        if (renovacion === pendiente) renovacion = null;
      });
    renovacion = pendiente;
  }
  return renovacion;
}

export async function api<T>(
  ruta: string,
  opciones: {
    metodo?: string;
    cuerpo?: unknown;
    formulario?: FormData;
    cabeceras?: Record<string, string>;
  } = {},
): Promise<T> {
  const sesion = ruta.startsWith('/auth/') || ruta.startsWith('/info/') ? null : leerSesion();
  const version = versionSesion;
  const cabeceras: Record<string, string> = { ...opciones.cabeceras };
  if (opciones.cuerpo !== undefined) cabeceras['Content-Type'] = 'application/json';
  const enviar = (token: string | null) =>
    fetch(BASE + ruta, {
      method:
        opciones.metodo ?? (opciones.cuerpo !== undefined || opciones.formulario ? 'POST' : 'GET'),
      headers: token ? { ...cabeceras, Authorization: `Bearer ${token}` } : cabeceras,
      body:
        opciones.formulario ??
        (opciones.cuerpo !== undefined ? JSON.stringify(opciones.cuerpo) : undefined),
    });
  let r: Response;
  try {
    const vencido = !!sesion && sesion.expira <= Date.now();
    const token = vencido ? await renovar(sesion.token) : (sesion?.token ?? null);
    r = await enviar(token);
    if (r.status === 401 && sesion && !vencido && version === versionSesion) {
      const nuevo = await renovar(sesion.token);
      if (nuevo) r = await enviar(nuevo);
    }
  } catch (e) {
    if (e instanceof ErrorApi) throw e;
    throw new ErrorApi('Sin conexión. Revisa tu internet e intenta de nuevo.', 0);
  }
  if (r.status === 401 && ruta !== '/auth/login' && version === versionSesion) {
    limpiarSesion();
    window.location.assign('/ingreso?vencida=1');
  }
  if (!r.ok) {
    let detalle: { detail?: string; codigo?: string } | null = null;
    try {
      detalle = await r.json();
    } catch {
      /* respuesta sin cuerpo */
    }
    throw new ErrorApi(
      detalle?.detail ?? `El servidor respondió ${r.status}.`,
      r.status,
      detalle?.codigo,
    );
  }
  return (r.status === 204 ? undefined : await r.json()) as T;
}

/**
 * Clave de idempotencia (UUID v4) para operaciones que mueven dinero: el backend no repite
 * un pago con la misma clave. randomUUID solo existe en contextos seguros (https o localhost).
 */
export function nuevaClave(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const b = crypto.getRandomValues(new Uint8Array(16));
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;
  const h = Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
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
}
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
  estado: string;
  dictamen: string | null;
  fechaSolicitud: string;
  montoAprobado: number | null;
  cuotaMensual: number | null;
}
export interface Aviso {
  id: string;
  tipo: string;
  titulo: string;
  texto: string;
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
  consentimiento: {
    idConsentimiento: number;
    fechaOtorgamiento: string;
    vigenteHasta: string;
  } | null;
  avisos: Aviso[];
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
export type Simulacion = components['schemas']['SimulacionDto'];

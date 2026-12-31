/**
 * Cliente de core-api para la app nativa. Solo admite las operaciones del socio (/auth/** y /movil/**) del contrato
 * compartido: cualquier otra no compila. Siempre HTTPS, con X-Correlation-Id y el JWT del almacén seguro.
 */
import type { Operacion } from '../../../shared/contracts/src/index.ts';
import type { AlmacenSeguro } from '../../../shared/contracts/src/movil-nativa.ts';

export type OperacionSocio = Extract<Operacion, `${string} /movil/${string}` | `${string} /auth/${string}`>;

export class ErrorApi extends Error {
  readonly estado: number;
  readonly codigo?: string;
  constructor(mensaje: string, estado: number, codigo?: string) {
    super(mensaje);
    this.estado = estado;
    this.codigo = codigo;
  }
}

type Fetch = (url: string, init: { method: string; headers: Record<string, string>; body?: string }) => Promise<{
  status: number;
  ok: boolean;
  json(): Promise<unknown>;
}>;

export interface OpcionesCliente {
  base: string;
  fetch: Fetch;
  almacen: Pick<AlmacenSeguro, 'leerToken' | 'borrarToken'>;
  /** Identificador aleatorio (crypto.randomUUID en el dispositivo). */
  generarId: () => string;
  /** Se invoca cuando core-api responde 401: la sesión se borró del almacén. */
  alVencerSesion?: () => void;
}

/** Mismo formato que acepta FiltroCorrelacion en core-api. */
export const CORRELACION = /^[A-Za-z0-9._-]{8,64}$/;

export function crearCliente(o: OpcionesCliente) {
  const base = new URL(o.base);
  if (base.protocol !== 'https:') throw new Error('La app nativa solo habla HTTPS con core-api.');
  let raiz = o.base;
  while (raiz.endsWith('/')) raiz = raiz.slice(0, -1);

  return async function llamar<T>(
    operacion: OperacionSocio,
    parametros: Record<string, string | number> = {},
    cuerpo?: unknown,
  ): Promise<{ datos: T; correlacion: string }> {
    const [metodo, plantilla] = operacion.split(' ') as [string, string];
    const ruta = plantilla.replace(/\{(\w+)\}/g, (_, p: string) => {
      const v = parametros[p];
      if (v === undefined) throw new Error(`Falta el parámetro de ruta «${p}».`);
      return encodeURIComponent(String(v));
    });
    const correlacion = o.generarId();
    if (!CORRELACION.test(correlacion)) throw new Error('Identificador de correlación inválido.');
    const cabeceras: Record<string, string> = { Accept: 'application/json', 'X-Correlation-Id': correlacion };
    const token = ruta === '/auth/login' ? null : await o.almacen.leerToken();
    if (token) cabeceras.Authorization = `Bearer ${token}`;
    if (cuerpo !== undefined) cabeceras['Content-Type'] = 'application/json';
    let r: Awaited<ReturnType<Fetch>>;
    try {
      r = await o.fetch(raiz + ruta, {
        method: metodo,
        headers: cabeceras,
        body: cuerpo === undefined ? undefined : JSON.stringify(cuerpo),
      });
    } catch {
      // Un fallo de la fijación de certificados también llega aquí: nunca se reintenta sin ella.
      throw new ErrorApi('Sin conexión segura con la cooperativa.', 0);
    }
    if (r.status === 401 && ruta !== '/auth/login' && ruta !== '/auth/salir') {
      await o.almacen.borrarToken();
      o.alVencerSesion?.();
    }
    if (!r.ok) {
      const p = (await r.json().catch(() => null)) as { detail?: string; codigo?: string } | null;
      throw new ErrorApi(p?.detail ?? `El servidor respondió ${r.status}.`, r.status, p?.codigo);
    }
    return { datos: (r.status === 204 ? undefined : await r.json()) as T, correlacion };
  };
}

export type Llamar = ReturnType<typeof crearCliente>;

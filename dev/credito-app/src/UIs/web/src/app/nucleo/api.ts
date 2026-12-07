import { HttpClient, HttpErrorResponse, HttpInterceptorFn, HttpParams } from '@angular/common/http';
import { Injectable, inject, signal, computed } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, firstValueFrom, from, switchMap, throwError } from 'rxjs';
import type { components } from './openapi.generated';

/** Cliente de core-api. Rutas relativas: en desarrollo el proxy y en producción nginx envían /api al backend. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/v1';

  get<T>(
    ruta: string,
    params?: Record<string, string | number | boolean | null | undefined>,
  ): Promise<T> {
    let p = new HttpParams();
    for (const [k, v] of Object.entries(params ?? {}))
      if (v !== null && v !== undefined && v !== '') p = p.set(k, String(v));
    return firstValueFrom(this.http.get<T>(this.base + ruta, { params: p }));
  }

  post<T>(ruta: string, cuerpo: unknown = {}): Promise<T> {
    return firstValueFrom(this.http.post<T>(this.base + ruta, cuerpo));
  }

  put<T>(ruta: string, cuerpo: unknown): Promise<T> {
    return firstValueFrom(this.http.put<T>(this.base + ruta, cuerpo));
  }

  subir<T>(ruta: string, datos: FormData): Promise<T> {
    return firstValueFrom(this.http.post<T>(this.base + ruta, datos));
  }

  /** Descarga un archivo autenticado y lo guarda con el nombre indicado. */
  async descargar(ruta: string, nombre: string): Promise<void> {
    let archivo: Blob;
    try {
      archivo = await firstValueFrom(this.http.get(this.base + ruta, { responseType: 'blob' }));
    } catch (e) {
      // Con responseType blob, el problem+json del backend llega como Blob: se lee para mostrar su detalle.
      if (e instanceof HttpErrorResponse && e.error instanceof Blob) {
        let cuerpo: unknown = null;
        try {
          cuerpo = JSON.parse(await e.error.text());
        } catch {
          /* sin detalle */
        }
        throw new HttpErrorResponse({
          error: cuerpo,
          status: e.status,
          statusText: e.statusText,
          url: e.url ?? undefined,
        });
      }
      throw e;
    }
    const url = URL.createObjectURL(archivo);
    const enlace = document.createElement('a');
    enlace.href = url;
    enlace.download = nombre;
    document.body.appendChild(enlace);
    enlace.click();
    enlace.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30_000);
  }
}

/** Mensaje legible a partir de un error HTTP (application/problem+json del backend). */
export function mensajeError(e: unknown): string {
  if (e instanceof HttpErrorResponse) {
    if (e.status === 0) return 'No hay conexión con el servidor. Revisa tu red e intenta de nuevo.';
    const detalle =
      e.error && typeof e.error === 'object' && 'detail' in e.error ? String(e.error.detail) : null;
    return detalle ?? `El servidor respondió ${e.status}.`;
  }
  return 'Ocurrió un error inesperado.';
}

export type Rol =
  'ASESOR' | 'ANALISTA' | 'RIESGO' | 'COMITE' | 'OPERACIONES' | 'CARTERA' | 'COBRANZA' | 'ADMIN';
export interface Usuario {
  usuario: string;
  nombre: string;
  rol: Rol;
  agencia: string;
}

const CLAVE = 'credito.web.sesion';
export type RespuestaSesion = Omit<components['schemas']['SesionDto'], 'usuario'> & {
  usuario: Usuario;
};
export type Simulacion = components['schemas']['SimulacionDto'];
type SesionGuardada = Pick<RespuestaSesion, 'token' | 'usuario' | 'refreshToken'> & {
  expira: number;
};

@Injectable({ providedIn: 'root' })
export class Sesion {
  private readonly estado = signal<SesionGuardada | null>(leer());
  private renovacion: Promise<string | null> | null = null;
  private versionSesion = 0;
  readonly version = () => this.versionSesion;
  readonly usuario = computed(() => this.estado()?.usuario ?? null);
  readonly token = () => {
    const s = this.estado();
    return s && s.expira > Date.now() ? s.token : null;
  };
  readonly puedeRenovar = () => !!this.estado()?.refreshToken;

  iniciar(respuesta: RespuestaSesion): void {
    this.versionSesion++;
    this.renovacion = null;
    this.guardar(respuesta);
  }

  private guardar({ token, usuario, refreshToken, expiraEn }: RespuestaSesion): void {
    const s = { token, usuario, refreshToken, expira: Date.now() + expiraEn * 1000 };
    this.estado.set(s);
    try {
      sessionStorage.setItem(CLAVE, JSON.stringify(s));
    } catch {
      /* almacenamiento no disponible */
    }
  }

  cerrar(): void {
    const refreshToken = this.estado()?.refreshToken;
    this.limpiar();
    if (refreshToken) void this.enviar('cerrar', refreshToken).catch(() => {});
  }

  limpiar(): void {
    this.versionSesion++;
    this.renovacion = null;
    this.estado.set(null);
    try {
      sessionStorage.removeItem(CLAVE);
    } catch {
      /* sin almacenamiento */
    }
  }

  renovar(tokenAnterior: string | null): Promise<string | null> {
    const actual = this.estado();
    if (!actual?.refreshToken) return Promise.resolve(null);
    const token = this.token();
    if (token && token !== tokenAnterior) return Promise.resolve(token);
    if (!this.renovacion) {
      const pendiente = this.enviar('renovar', actual.refreshToken)
        .catch(() => {
          throw new HttpErrorResponse({ status: 0 });
        })
        .then(async (respuesta) => {
          if (respuesta.status === 401) return null;
          if (!respuesta.ok) throw new HttpErrorResponse({ status: respuesta.status });
          const nueva = (await respuesta.json()) as RespuestaSesion;
          if (this.estado() !== actual) return null;
          this.guardar(nueva);
          return nueva.token;
        })
        .finally(() => {
          if (this.renovacion === pendiente) this.renovacion = null;
        });
      this.renovacion = pendiente;
    }
    return this.renovacion;
  }

  private enviar(accion: 'cerrar' | 'renovar', refreshToken: string): Promise<Response> {
    return fetch('/api/v1/auth/' + accion, {
      method: 'POST',
      keepalive: accion === 'cerrar',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    });
  }

  puede(...roles: Rol[]): boolean {
    const r = this.usuario()?.rol;
    return !!r && (r === 'ADMIN' || roles.includes(r));
  }
}

function leer(): SesionGuardada | null {
  try {
    const s = JSON.parse(sessionStorage.getItem(CLAVE) ?? 'null');
    return s && (s.refreshToken || s.expira > Date.now()) ? s : null;
  } catch {
    return null;
  }
}

export const interceptorAutenticacion: HttpInterceptorFn = (req, next) => {
  const sesion = inject(Sesion);
  const router = inject(Router);
  if (
    !req.url.startsWith('/api/') ||
    req.url.startsWith('/api/v1/info/') ||
    /\/auth\/(login|renovar|cerrar|recuperar|demo)(\/|$)/.test(req.url)
  )
    return next(req);
  const token = sesion.token();
  const version = sesion.version();
  const enviar = (t: string | null) =>
    next(t ? req.clone({ setHeaders: { Authorization: `Bearer ${t}` } }) : req);
  const primerIntento =
    !token && sesion.puedeRenovar()
      ? from(sesion.renovar(null)).pipe(switchMap(enviar))
      : enviar(token);
  return primerIntento.pipe(
    catchError((e: HttpErrorResponse) => {
      if (e.status !== 401 || sesion.version() !== version) return throwError(() => e);
      return from(token ? sesion.renovar(token) : Promise.resolve(null)).pipe(
        switchMap((nuevo) => {
          if (sesion.version() !== version) return throwError(() => e);
          if (nuevo) return enviar(nuevo);
          sesion.limpiar();
          void router.navigate(['/ingreso'], { queryParams: { vencida: 1 } });
          return throwError(() => e);
        }),
      );
    }),
  );
};

export const requiereSesion: CanActivateFn = () => {
  const sesion = inject(Sesion);
  return sesion.token() || sesion.puedeRenovar()
    ? true
    : inject(Router).createUrlTree(['/ingreso']);
};

export const ETAPAS = [
  { id: 1, nombre: 'Solicitud y captación', corto: 'Captación' },
  { id: 2, nombre: 'Recolección de datos', corto: 'Datos' },
  { id: 3, nombre: 'Evaluación y score', corto: 'Score' },
  { id: 4, nombre: 'Decisión crediticia', corto: 'Decisión' },
  { id: 5, nombre: 'Formalización y desembolso', corto: 'Desembolso' },
  { id: 6, nombre: 'Seguimiento y cobranza', corto: 'Cobranza' },
] as const;

export const ROL_NOMBRE: Record<Rol, string> = {
  ASESOR: 'Asesora de negocios',
  ANALISTA: 'Analista de crédito',
  RIESGO: 'Analista de riesgo',
  COMITE: 'Comité de crédito',
  OPERACIONES: 'Oficial de operaciones',
  CARTERA: 'Analista de cartera',
  COBRANZA: 'Gestor de cobranza',
  ADMIN: 'Administración',
};

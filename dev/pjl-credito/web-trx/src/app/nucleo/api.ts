import { HttpClient, HttpErrorResponse, HttpInterceptorFn, HttpParams } from '@angular/common/http';
import { Injectable, OnDestroy, inject, signal, computed } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import type { RolPersonal } from './contratos';
import { catchError, finalize, firstValueFrom, throwError } from 'rxjs';

/** Cliente de core-api. Rutas relativas: en desarrollo el proxy y en producción nginx envían /api al backend. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);
  private readonly sesion = inject(Sesion);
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

  patch<T>(ruta: string, cuerpo: unknown): Promise<T> {
    return firstValueFrom(this.http.patch<T>(this.base + ruta, cuerpo));
  }

  /**
   * Cierra la sesión en el servidor, que termina todas las de la cuenta: las demás pestañas se enteran aquí mismo.
   * Va antes de borrar el token; sin red, el token vence solo.
   */
  salir(): void {
    this.sesion.avisarSalida();
    this.post('/auth/salir').catch(() => undefined);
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
    const detalle = detalleDe(e);
    if (detalle) return detalle;
    if (e.status === 429) {
      const minutos = Math.ceil(Number(e.headers.get('Retry-After')) / 60); // llega en segundos
      const cuanto = minutos > 1 ? `${minutos} minutos` : 'un minuto';
      return `Hiciste demasiadas peticiones seguidas. Espera ${cuanto} y vuelve a intentar.`;
    }
    return `El servidor respondió ${e.status}.`;
  }
  return 'Ocurrió un error inesperado.';
}

const detalleDe = (e: HttpErrorResponse): string | null => {
  const texto = e.error && typeof e.error === 'object' ? (e.error.detail ?? e.error.mensaje) : null;
  return texto == null ? null : String(texto);
};

/** Código de negocio del error, para reaccionar a un caso concreto. */
export const codigoError = (e: unknown): string | null =>
  e instanceof HttpErrorResponse ? (e.error?.codigo ?? null) : null;

/** Error al abrir un expediente o un crédito: el servidor no distingue lo ajeno de lo inexistente. */
export function errorAlAbrir(e: unknown, que: string): string {
  if (!(e instanceof HttpErrorResponse) || e.status !== 404) return mensajeError(e);
  return `${detalleDe(e) ?? `${que} no existe.`} También puede estar a cargo de otra agencia o persona.`;
}

/** Roles del personal: vienen del contrato compartido (@pjl/shared-contracts). */
export type Rol = RolPersonal;
export interface Usuario {
  usuario: string;
  nombre: string;
  rol: Rol;
  agencia: string;
}

const CLAVE = 'pjl.web.sesion';
const USO = 'pjl.web.actividad';
/** Cada usuario guarda los suyos con esta clave y su nombre (ver `borradores.ts`). */
export const BORRADORES = 'pjl.web.borradores.';
/** Canal entre pestañas: lleva el usuario que cerró su sesión. */
const SALIDAS = 'pjl.web.sesion';

interface EstadoSesion {
  token: string;
  usuario: Usuario;
  expira: number;
  /** Vida del token en ms: con ella se decide cuándo renovarlo. Sin ella no se renueva. */
  dura?: number;
  /** Otro ingreso reciente de la cuenta, que podría seguir abierto en otro equipo. */
  ingresoAnterior?: string | null;
  /** La clave venció o es provisional: solo se puede cambiarla. */
  debeCambiarClave?: boolean;
}

@Injectable({ providedIn: 'root' })
export class Sesion implements OnDestroy {
  private readonly estado = signal<EstadoSesion | null>(leer());
  readonly actual = this.estado.asReadonly();
  readonly usuario = computed(() => this.estado()?.usuario ?? null);
  /** Función y no `computed`: el vencimiento depende del reloj, que no avisa cambios. */
  readonly token = (): string | null => {
    const s = this.estado();
    return s && s.expira > Date.now() ? s.token : null;
  };
  /** Lo buscado en cada lista (ver `busqueda.ts`). Se borra al salir y al ingresar: no pasa a otra persona. */
  readonly busquedas = new Map<string, string>();

  /** Último uso por la persona: también sobrevive a una recarga (ver `inactividad.ts`). */
  ultimoUso = leerUso();
  private usoGuardado = 0;
  /** Envíos (todo menos consultas) que aún no responden. */
  envios = 0;
  /** Lo que hay que olvidar de la memoria cuando la sesión se cierra, sea cual sea el motivo. */
  readonly alCerrar = new Set<() => void>();
  private readonly salidas =
    typeof BroadcastChannel === 'function' ? new BroadcastChannel(SALIDAS) : null;

  constructor() {
    if (!this.estado()) borrarBorradores(); // los que dejó una sesión que venció con la página cerrada
  }

  ngOnDestroy(): void {
    this.salidas?.close();
  }

  avisarSalida(): void {
    const usuario = this.usuario()?.usuario;
    if (usuario) this.salidas?.postMessage(usuario);
  }

  /** Avisa cuando esta misma cuenta cierra su sesión en otra pestaña. */
  alSalirEnOtra(hacer: () => void): void {
    if (!this.salidas) return;
    this.salidas.onmessage = (e) => {
      if (e.data === this.usuario()?.usuario) hacer();
    };
  }

  iniciar(
    token: string,
    usuario: Usuario,
    expiraEnSeg: number,
    ingresoAnterior?: string | null,
    debeCambiarClave?: boolean,
  ): void {
    const dura = expiraEnSeg * 1000;
    this.usoGuardado = 0;
    this.usar();
    this.busquedas.clear();
    const expira = Date.now() + dura;
    this.escribir({ token, usuario, expira, dura, ingresoAnterior, debeCambiarClave });
  }

  /** Cambia el token por el renovado, si la sesión sigue siendo la misma. */
  renovar(anterior: string, token: string, expiraEnSeg: number): void {
    const s = this.estado();
    if (s?.token !== anterior) return;
    const expira = Date.now() + expiraEnSeg * 1000;
    // Cerca de la duración máxima el servidor ya no la alarga: se deja de pedir
    const dura = expira - s.expira > 30_000 ? expiraEnSeg * 1000 : undefined;
    this.escribir({ ...s, token, expira, dura });
  }

  /** El servidor respondió que la clave venció: desde aquí solo se puede cambiarla. */
  exigirCambioDeClave(): void {
    const s = this.estado();
    if (s && !s.debeCambiarClave) this.escribir({ ...s, debeCambiarClave: true });
  }

  usar(): void {
    this.ultimoUso = Date.now();
    if (this.ultimoUso - this.usoGuardado < 1000) return;
    this.usoGuardado = this.ultimoUso;
    try {
      sessionStorage.setItem(USO, String(this.ultimoUso));
    } catch {
      /* almacenamiento no disponible */
    }
  }

  private escribir(s: EstadoSesion): void {
    this.estado.set(s);
    try {
      sessionStorage.setItem(CLAVE, JSON.stringify(s));
    } catch {
      /* almacenamiento no disponible */
    }
  }

  /** Único punto por el que termina una sesión: al salir, al vencer o porque el servidor la rechazó. */
  cerrar(): void {
    this.estado.set(null);
    this.alCerrar.forEach((olvidar) => olvidar());
    borrarBorradores();
    this.busquedas.clear();
    try {
      sessionStorage.removeItem(CLAVE);
      sessionStorage.removeItem(USO);
    } catch {
      /* sin almacenamiento */
    }
  }

  /** Pantallas de lectura: ADMIN las abre todas. */
  puede(...roles: Rol[]): boolean {
    const r = this.usuario()?.rol;
    return !!r && (r === 'ADMIN' || roles.includes(r));
  }

  /** Acciones de negocio: la API no las abre a ADMIN. */
  actua(...roles: Rol[]): boolean {
    return roles.some((r) => this.es(r));
  }

  es(rol: Rol): boolean {
    return this.usuario()?.rol === rol;
  }
}

/** Las solicitudes sin terminar llevan datos personales de socios: no quedan en el navegador sin una sesión abierta. */
function borrarBorradores(): void {
  try {
    Object.keys(sessionStorage)
      .filter((k) => k.startsWith(BORRADORES))
      .forEach((k) => sessionStorage.removeItem(k));
  } catch {
    /* sin almacenamiento */
  }
}

function leerUso(): number {
  try {
    return Number(sessionStorage.getItem(USO)) || Date.now();
  } catch {
    return Date.now();
  }
}

function leer(): EstadoSesion | null {
  try {
    const s = JSON.parse(sessionStorage.getItem(CLAVE) ?? 'null');
    return s && s.expira > Date.now() ? s : null;
  } catch {
    return null;
  }
}

export const interceptorAutenticacion: HttpInterceptorFn = (req, next) => {
  const sesion = inject(Sesion);
  const router = inject(Router);
  const token = sesion.token();
  const conToken =
    token && req.url.startsWith('/api/')
      ? req.clone({ setHeaders: { Authorization: `Bearer ${token}` } })
      : req;
  const envio = req.method !== 'GET';
  if (envio) sesion.envios++;
  return next(conToken).pipe(
    finalize(() => {
      if (envio) sesion.envios--;
    }),
    catchError((e: HttpErrorResponse) => {
      if (e.status === 401 && !/\/auth\/(login|salir)$/.test(req.url)) {
        sesion.cerrar();
        void router.navigate(['/ingreso'], { queryParams: { vencida: 1 } });
      }
      if (e.status === 403) {
        // En una descarga el error llega como Blob
        void (async () => {
          let cuerpo = e.error;
          if (cuerpo instanceof Blob) {
            try {
              cuerpo = JSON.parse(await cuerpo.text());
            } catch {
              return;
            }
          }
          if (cuerpo?.codigo !== 'CLAVE_VENCIDA') return;
          sesion.exigirCambioDeClave();
          await router.navigate(['/cambiar-clave']);
        })();
      }
      return throwError(() => e);
    }),
  );
};

export const requiereSesion: CanActivateFn = () => {
  const sesion = inject(Sesion);
  if (!sesion.token()) return inject(Router).createUrlTree(['/ingreso']);
  return sesion.actual()?.debeCambiarClave
    ? inject(Router).createUrlTree(['/cambiar-clave'])
    : true;
};

/** Solo con uno de estos roles, sin la excepción de ADMIN: la API no se lo abre. */
export function soloRol(...roles: Rol[]): CanActivateFn {
  return () => {
    const sesion = inject(Sesion);
    return sesion.actua(...roles) ? true : inject(Router).createUrlTree(['/panel']);
  };
}

/** Roles que leen expedientes y cartera: los mismos de `frontera/Acceso.groovy` en core-api. */
export const LEE_EXPEDIENTE: Rol[] = [
  'ASESOR',
  'ANALISTA',
  'RIESGO',
  'COMITE',
  'OPERACIONES',
  'JEFE_AGENCIA',
  'CUMPLIMIENTO',
];
/** Operaciones concilia con el core; Riesgos solo lee. */
export const LEE_CONCILIACION: Rol[] = ['OPERACIONES', 'RIESGO'];
/** Pedidos del titular: Cumplimiento y el comité los responden; el Jefe de Agencia sigue los de su agencia. */
export const LEE_PEDIDOS: Rol[] = ['CUMPLIMIENTO', 'COMITE', 'JEFE_AGENCIA'];
/** Operaciones confirma los recaudos; Cartera y quien los propuso los consultan. */
export const LEE_RECAUDOS: Rol[] = ['OPERACIONES', 'CARTERA', 'COBRANZA'];
export const LEE_CARTERA: Rol[] = [
  'CARTERA',
  'COBRANZA',
  'OPERACIONES',
  'RIESGO',
  'ANALISTA',
  'COMITE',
  'JEFE_AGENCIA',
];

/**
 * Guarda RBAC de la Web Trx: la ruta solo se abre con uno de los roles (ADMIN siempre).
 * Es solo experiencia de uso: core-api vuelve a autorizar cada petición (@PreAuthorize, SAD §12).
 */
export function requiereRol(...roles: Rol[]): CanActivateFn {
  return () => {
    const sesion = inject(Sesion);
    if (!sesion.token()) return inject(Router).createUrlTree(['/ingreso']);
    return sesion.puede(...roles) ? true : inject(Router).createUrlTree(['/panel']);
  };
}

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
  JEFE_AGENCIA: 'Jefe de agencia',
  CARTERA: 'Analista de cartera',
  COBRANZA: 'Gestor de cobranza',
  CUMPLIMIENTO: 'Oficial de cumplimiento',
  ADMIN: 'Administración',
};

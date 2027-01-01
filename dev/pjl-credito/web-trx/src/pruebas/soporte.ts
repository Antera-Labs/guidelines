import {
  HttpErrorResponse,
  HttpInterceptorFn,
  HttpResponse,
  provideHttpClient,
  withInterceptors,
} from '@angular/common/http';
import { Location } from '@angular/common';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import {
  Router,
  provideRouter,
  withComponentInputBinding,
  withNavigationErrorHandler,
} from '@angular/router';
import { Observable, of, throwError } from 'rxjs';
import { App } from '../app/app';
import { routes } from '../app/app.routes';
import { Rol, interceptorAutenticacion } from '../app/nucleo/api';
import { recargarSiFaltaFragmento } from '../app/nucleo/recarga';

/** La CSP no admite el atributo `style` escrito como texto: en las plantillas se usa `[style.propiedad]` o una clase. */
const ponerAtributo = Element.prototype.setAttribute;
Element.prototype.setAttribute = function (nombre, valor) {
  if (nombre === 'style') throw new Error(`Estilo en línea que la CSP bloquea: ${valor}`);
  ponerAtributo.call(this, nombre, valor);
};

/** Respuesta del backend de prueba: un valor, una función de la petición o un `fallo(estado, detalle)`. */
type Respuesta = unknown;
export interface Peticion {
  clave: string;
  cuerpo: any;
  parametros: Record<string, string>;
  autorizacion: string | null;
}
class Fallo {
  constructor(
    readonly estado: number,
    readonly detalle?: string,
    readonly codigo?: string,
  ) {}
}
export const fallo = (estado: number, detalle?: string, codigo?: string) =>
  new Fallo(estado, detalle, codigo);

/**
 * Abre una ruta real de la aplicación (con sus guardas e interceptor) y sustituye solo la red.
 * Una petición sin respuesta definida recibe 404 y queda en `inesperadas`: no se inventan respuestas del backend.
 */
export class Pantalla {
  readonly peticiones: Peticion[] = [];
  readonly inesperadas: string[] = [];
  private vista!: ComponentFixture<App>;

  private constructor(readonly respuestas: Record<string, Respuesta>) {}

  static async abrir(
    ruta: string,
    rol: Rol | null,
    respuestas: Record<string, Respuesta>,
  ): Promise<Pantalla> {
    const p = new Pantalla(respuestas);
    if (rol) iniciarSesion(rol);
    Element.prototype.scrollTo = () => undefined; // jsdom no los implementa
    Element.prototype.scrollIntoView = () => undefined;
    TestBed.configureTestingModule({
      providers: [
        provideRouter(
          routes,
          withComponentInputBinding(),
          withNavigationErrorHandler(recargarSiFaltaFragmento),
        ),
        provideHttpClient(withInterceptors([interceptorAutenticacion, p.red])),
      ],
    });
    p.vista = TestBed.createComponent(App); // el componente raíz real, con lo que vigila todas las rutas
    await p.ir(ruta);
    return p;
  }

  private readonly red: HttpInterceptorFn = (req): Observable<HttpResponse<unknown>> => {
    const clave = `${req.method} ${req.url.replace('/api/v1', '')}`;
    this.peticiones.push({
      clave,
      cuerpo: req.body,
      parametros: Object.fromEntries(
        req.params.keys().map((k) => [k, req.params.get(k) as string]),
      ),
      autorizacion: req.headers.get('Authorization'),
    });
    if (!(clave in this.respuestas)) {
      this.inesperadas.push(clave);
      return throwError(() => new HttpErrorResponse({ status: 404, url: req.url }));
    }
    const r = this.respuestas[clave];
    const valor = typeof r === 'function' ? r(req.body) : r;
    if (valor instanceof Observable) return valor as Observable<HttpResponse<unknown>>;
    return valor instanceof Fallo
      ? throwError(
          () =>
            new HttpErrorResponse({
              status: valor.estado,
              url: req.url,
              error: valor.detalle ? { detail: valor.detalle, codigo: valor.codigo } : null,
            }),
        )
      : of(
          new HttpResponse({
            status: 200,
            body: valor instanceof Blob ? valor : structuredClone(valor),
          }),
        );
  };

  get url(): string {
    return TestBed.inject(Router).url;
  }
  get raiz(): HTMLElement {
    return this.vista.nativeElement;
  }
  get texto(): string {
    return (this.raiz.textContent ?? '').replace(/\s+/g, ' ');
  }

  async ir(ruta: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(ruta);
    await this.reposo();
  }

  /** El botón «Atrás» del navegador. */
  async atras(): Promise<void> {
    TestBed.inject(Router).setUpLocationChangeListener();
    TestBed.inject(Location).back();
    await this.reposo(50);
  }

  /** Deja terminar promesas, temporizadores cortos y el dibujado. */
  async reposo(ms = 0): Promise<void> {
    if (ms) await new Promise((r) => setTimeout(r, ms));
    for (let i = 0; i < 4; i++) {
      await new Promise((r) => setTimeout(r));
      this.vista.detectChanges();
    }
  }

  uno<T extends HTMLElement>(selector: string): T {
    const e = this.raiz.querySelector<T>(selector);
    if (!e) throw new Error(`No está «${selector}» en: ${this.texto.slice(0, 600)}`);
    return e;
  }

  boton(texto: string): HTMLButtonElement {
    const b = [...this.raiz.querySelectorAll<HTMLButtonElement>('button')].find((x) =>
      `${x.textContent?.replace(/\s+/g, ' ')} ${x.getAttribute('aria-label') ?? ''}`.includes(
        texto,
      ),
    );
    if (!b) throw new Error(`No está el botón «${texto}» en: ${this.texto.slice(0, 600)}`);
    return b;
  }

  async pulsar(texto: string): Promise<void> {
    this.boton(texto).click();
    await this.reposo();
  }

  async clic(selector: string): Promise<void> {
    this.uno(selector).click();
    await this.reposo();
  }

  /** Escribe en un campo (por su nombre o id), elige una opción por su valor o texto, o marca una casilla, como lo haría una persona. */
  async llenar(nombre: string, valor: string | number | boolean): Promise<void> {
    const campo = this.uno<HTMLInputElement | HTMLSelectElement>(
      `[name="${nombre}"], [id="${nombre}"]`,
    );
    if ('options' in campo) {
      const i = [...campo.options].findIndex(
        (o) => o.value === valor || !!o.textContent?.includes(String(valor)),
      );
      if (i < 0) throw new Error(`«${nombre}» no tiene la opción ${valor}`);
      campo.selectedIndex = i;
      campo.dispatchEvent(new Event('change'));
    } else if (campo.type === 'checkbox') {
      if ((campo as HTMLInputElement).checked !== valor) campo.click();
    } else {
      campo.value = String(valor);
      campo.dispatchEvent(new Event('input'));
    }
    await this.reposo();
  }

  /** Última petición con esa clave; falla si no se hizo. */
  enviada(clave: string): Peticion {
    const p = this.peticiones.filter((x) => x.clave === clave).at(-1);
    if (!p)
      throw new Error(`No se pidió ${clave}: ${this.peticiones.map((x) => x.clave).join(', ')}`);
    return p;
  }
  veces(clave: string): number {
    return this.peticiones.filter((x) => x.clave === clave).length;
  }
}

export function iniciarSesion(rol: Rol, expiraEnMs = 3_600_000): void {
  sessionStorage.setItem(
    'pjl.web.sesion',
    JSON.stringify({
      token: 'token-de-prueba',
      usuario: { usuario: rol.toLowerCase(), nombre: 'Ana Prueba', rol, agencia: 'Matriz' },
      expira: Date.now() + expiraEnMs,
    }),
  );
}

/** Solicitud sintética de las listas. */
export function solicitud(id: number, cambios: Record<string, unknown> = {}) {
  return {
    idSolicitud: id,
    numero: `SC-${id}`,
    socio: `Socio ${id}`,
    cedula: '1100000000',
    producto: 'Microcrédito',
    montoSolicitado: 1000 * id,
    plazoMeses: 12,
    estado: 'EN_PROCESO',
    subetapa: 'Validación de identidad',
    ...cambios,
  };
}

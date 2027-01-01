import type { Root } from 'react-dom/client';
import { vi } from 'vitest';

interface Peticion {
  clave: string;
  cuerpo: any;
  autorizacion: string | undefined;
  idempotencia: string | undefined;
}
class Fallo {
  constructor(
    readonly estado: number,
    readonly detalle?: string,
    readonly codigo?: string,
    readonly cabeceras?: Record<string, string>,
    readonly cuerpo?: object,
  ) {}
}
/** Respuesta de error del servidor; con estado 0, la red no responde. */
export const fallo = (
  estado: number,
  detalle?: string,
  codigo?: string,
  cabeceras?: Record<string, string>,
) => new Fallo(estado, detalle, codigo, cabeceras);
/** Error con un cuerpo propio, distinto del habitual `{detail, codigo}`. */
export const falloCon = (estado: number, cuerpo: object) =>
  new Fallo(estado, undefined, undefined, undefined, cuerpo);

const raices: Root[] = [];
vi.mock('react-dom/client', async (original) => {
  const cliente = await original<typeof import('react-dom/client')>();
  const createRoot: typeof cliente.createRoot = (...args) => {
    const raiz = cliente.createRoot(...args);
    raices.push(raiz);
    return raiz;
  };
  return { ...cliente, createRoot };
});
/**
 * Desmonta las apps abiertas. Sus avisos (4,5 s) y reintentos (1 s) siguen contando al terminar la prueba: si vencen
 * cuando jsdom ya se cerró, React falla y vitest da la corrida por mala aunque todas las pruebas pasen.
 */
export async function cerrarApps(): Promise<void> {
  raices.splice(0).forEach((raiz) => raiz.unmount());
  await new Promise((r) => setTimeout(r)); // React termina de limpiar en la siguiente vuelta
}

/** La CSP no admite el atributo `style` escrito como texto. React asigna cada propiedad por separado, y eso sí se admite. */
const ponerAtributo = Element.prototype.setAttribute;
Element.prototype.setAttribute = function (nombre, valor) {
  if (nombre === 'style') throw new Error(`Estilo en línea que la CSP bloquea: ${valor}`);
  ponerAtributo.call(this, nombre, valor);
};

/** Arranca la app real (main.tsx: rutas, caché y avisos) en una dirección y sustituye solo la red. */
export class App {
  readonly peticiones: Peticion[] = [];
  readonly raiz: HTMLElement;

  private constructor(readonly respuestas: Record<string, unknown>) {
    document.body.innerHTML = '<div id="raiz"></div>';
    this.raiz = document.getElementById('raiz')!;
  }

  static async abrir(
    ruta: string,
    respuestas: Record<string, unknown>,
    conSesion = true,
  ): Promise<App> {
    if (conSesion) {
      sessionStorage.setItem(
        'pjl.movil.sesion',
        JSON.stringify({ token: 'token-de-prueba', usuario: {}, expira: Date.now() + 3_600_000 }),
      );
    }
    history.replaceState(null, '', ruta);
    const app = new App(respuestas);
    vi.stubGlobal('fetch', app.red);
    vi.stubGlobal('scrollTo', () => undefined);
    Element.prototype.scrollIntoView = () => undefined; // jsdom no lo implementa
    vi.resetModules(); // cada prueba empieza con la caché vacía
    await import('../main');
    await vi.waitFor(() => app.uno('main'), { timeout: 4000, interval: 10 });
    await app.reposo();
    return app;
  }

  private readonly red = async (url: string, o: RequestInit): Promise<Response> => {
    const clave = `${o.method} ${url.replace('/api/v1', '')}`;
    this.peticiones.push({
      clave,
      cuerpo: typeof o.body === 'string' ? JSON.parse(o.body) : o.body,
      autorizacion: (o.headers as Record<string, string>).Authorization,
      idempotencia: (o.headers as Record<string, string>)['Idempotency-Key'],
    });
    const r = clave in this.respuestas ? this.respuestas[clave] : fallo(404, `Sin datos: ${clave}`);
    const valor = await (typeof r === 'function' ? r() : r);
    if (!(valor instanceof Fallo)) return Response.json(valor ?? {});
    if (valor.estado === 0) throw new TypeError('Failed to fetch');
    if (valor.cuerpo) return Response.json(valor.cuerpo, { status: valor.estado });
    return valor.detalle
      ? Response.json({ detail: valor.detalle, codigo: valor.codigo }, { status: valor.estado })
      : new Response('', { status: valor.estado, headers: valor.cabeceras });
  };

  get texto(): string {
    return (this.raiz.textContent ?? '').replace(/\s+/g, ' ');
  }

  async reposo(ms = 30): Promise<void> {
    await new Promise((r) => setTimeout(r, ms));
  }

  /** Espera a que aparezca un texto (la app reintenta una vez las consultas que fallan). */
  async ver(texto: string): Promise<void> {
    await vi.waitFor(
      () => {
        if (!this.texto.includes(texto)) throw new Error(`No aparece «${texto}» en: ${this.texto}`);
      },
      { timeout: 4000, interval: 20 },
    );
  }

  uno<T extends HTMLElement>(selector: string): T {
    const e = this.raiz.querySelector<T>(selector);
    if (!e) throw new Error(`No está «${selector}» en: ${this.texto}`);
    return e;
  }

  /** Espera a que exista el elemento (la app lo pinta tras responder la red). */
  private async esperar<T>(que: string, buscar: () => T | null | undefined): Promise<T> {
    return vi.waitFor(
      () => {
        const e = buscar();
        if (!e) throw new Error(`No está «${que}» en: ${this.texto}`);
        return e;
      },
      { timeout: 4000, interval: 10 },
    );
  }

  /** Pulsa un botón, enlace u opción por su texto o etiqueta. */
  async pulsar(texto: string): Promise<void> {
    const e = await this.esperar(texto, () =>
      [...this.raiz.querySelectorAll<HTMLElement>('button:not([disabled]), a, label')].find(
        (x) =>
          !x.closest('[inert]') &&
          `${x.textContent} ${x.getAttribute('aria-label') ?? ''}`.includes(texto),
      ),
    );
    (e.querySelector<HTMLElement>('input[type=radio], input[type=checkbox]') ?? e).click();
    await this.reposo();
  }

  /** Escribe en el campo cuya etiqueta contiene el texto. */
  async llenar(etiqueta: string, valor: string | number): Promise<void> {
    const campo = await this.esperar(etiqueta, () =>
      [...this.raiz.querySelectorAll<HTMLLabelElement>('label')]
        .find((l) => l.textContent?.includes(etiqueta))
        ?.querySelector<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>(
          'input, select, textarea',
        ),
    );
    await this.escribir(campo, valor);
  }

  async escribir(
    campo: HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement,
    valor: string | number,
  ): Promise<void> {
    // React sigue el valor con su propio descriptor: se usa el del prototipo, como hace el navegador
    const prototipo = Object.getPrototypeOf(campo) as object;
    Object.getOwnPropertyDescriptor(prototipo, 'value')!.set!.call(campo, String(valor));
    campo.dispatchEvent(
      new Event(campo instanceof HTMLSelectElement ? 'change' : 'input', { bubbles: true }),
    );
    await this.reposo();
  }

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

import { Injectable, inject, signal } from '@angular/core';
import { NavigationEnd, NavigationError, Router } from '@angular/router';
import { Sesion } from './api';

const MARCA = 'pjl.web.recarga';
/** Chrome y Edge, Firefox y Safari, en ese orden. */
const FALTA_FRAGMENTO =
  /failed to fetch dynamically imported module|error loading dynamically imported module|importing a module script failed/i;

/**
 * Cada pantalla se descarga al abrirla. Tras publicar una versión, una pestaña abierta pide archivos que ya no están: se
 * recarga en la ruta pedida, una sola vez. La marca sobrevive a la recarga y solo se quita cuando una pantalla abre bien,
 * así que un archivo que de verdad falta termina en un aviso y no en un bucle.
 */
@Injectable({ providedIn: 'root' })
export class Recarga {
  private readonly sesion = inject(Sesion);
  /** Ruta que no se pudo abrir ni recargando; la persona decide si lo intenta otra vez. */
  readonly pendiente = signal<string | null>(null);

  constructor() {
    inject(Router).events.subscribe((e) => {
      if (!(e instanceof NavigationEnd)) return;
      this.pendiente.set(null);
      try {
        sessionStorage.removeItem(MARCA);
      } catch {
        /* sin almacenamiento */
      }
    });
  }

  alFallar(e: NavigationError): void {
    if (!FALTA_FRAGMENTO.test(String((e.error as Error | null)?.message ?? e.error))) return;
    // Sin red la recarga perdería la página, y con un envío en curso no se sabría su resultado
    if (navigator.onLine && this.sesion.envios === 0 && this.marcar()) this.abrir(e.url);
    else this.pendiente.set(e.url);
  }

  /** Recarga la aplicación en una ruta. */
  abrir(url: string): void {
    if (location.pathname + location.search + location.hash !== url)
      history.pushState(null, '', url);
    location.reload();
  }

  /** Falso si ya se recargó por esto, o si no hay dónde recordarlo. */
  private marcar(): boolean {
    try {
      if (sessionStorage.getItem(MARCA)) return false;
      sessionStorage.setItem(MARCA, '1');
      return true;
    } catch {
      return false;
    }
  }
}

/** Para `withNavigationErrorHandler`. */
export const recargarSiFaltaFragmento = (e: NavigationError): void => inject(Recarga).alFallar(e);

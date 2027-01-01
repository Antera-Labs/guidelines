import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  afterNextRender,
  Injector,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { Api, Sesion } from './api';

/**
 * Minutos sin uso tras los que se cierra la sesión del personal. El plazo final lo define la cooperativa: se cambia solo
 * aquí, sin pasar de la vida del token en core-api (PJL_JWT_MINUTOS, 15 por defecto).
 */
export const INACTIVIDAD_MIN = 15;
const INACTIVIDAD_MS = INACTIVIDAD_MIN * 60_000;
const AVISO_MS = 60_000;

/**
 * Cierra la sesión sin uso, con un aviso previo, y renueva el token mientras la persona trabaja (las consultas en segundo
 * plano no cuentan). Compara marcas de tiempo, no solo temporizadores: el navegador los frena en una pestaña oculta.
 */
@Component({
  selector: 'pjl-guardia-sesion',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (aviso()) {
      <div class="velo">
        <div
          class="caja"
          role="alertdialog"
          aria-modal="true"
          aria-labelledby="inactiva-titulo"
          aria-describedby="inactiva-texto"
          (keydown.escape)="seguir()"
          (keydown.tab)="$event.preventDefault()"
        >
          <h2 id="inactiva-titulo">¿Sigues trabajando?</h2>
          <p id="inactiva-texto">
            Por seguridad, tu sesión se cerrará en un minuto si no la usas. Si tienes una solicitud
            sin enviar, se borrará para proteger los datos del socio.
          </p>
          <button #boton type="button" class="btn btn-primario" (click)="seguir()">
            Seguir trabajando
          </button>
        </div>
      </div>
    }
  `,
  styles: `
    :host {
      display: contents;
    }
    .velo {
      position: fixed;
      inset: 0;
      z-index: 90;
      display: grid;
      place-items: center;
      padding: 16px;
      background: rgba(10, 42, 71, 0.5);
    }
    .caja {
      width: min(420px, 100%);
      padding: 24px;
      border-radius: var(--r-10);
      background: var(--superficie);
      box-shadow: var(--sombra-3);
    }
    p {
      margin: 8px 0 18px;
    }
  `,
})
export class GuardiaSesion {
  private readonly api = inject(Api);
  private readonly sesion = inject(Sesion);
  private readonly router = inject(Router);
  private readonly boton = viewChild<ElementRef<HTMLButtonElement>>('boton');
  protected readonly aviso = signal(false);
  private readonly injector = inject(Injector);
  private renovada = 0;
  private previo: HTMLElement | null = null;

  constructor() {
    const gesto = () => {
      this.revisar(); // primero: si el plazo ya pasó, este gesto no revive la sesión
      if (this.sesion.token() && !this.aviso()) this.sesion.usar();
    };
    const revisar = () => this.revisar();
    const gestos = ['pointerdown', 'keydown', 'wheel', 'touchmove'];
    const reloj = setInterval(revisar, 1000);
    gestos.forEach((g) => window.addEventListener(g, gesto, { capture: true, passive: true }));
    document.addEventListener('visibilitychange', revisar);
    window.addEventListener('pageshow', revisar);
    this.sesion.alSalirEnOtra(() => {
      this.aviso.set(false);
      this.sesion.cerrar();
      void this.router.navigate(['/ingreso'], { queryParams: { cerrada: 1 } });
    });
    inject(DestroyRef).onDestroy(() => {
      clearInterval(reloj);
      gestos.forEach((g) => window.removeEventListener(g, gesto, { capture: true }));
      document.removeEventListener('visibilitychange', revisar);
      window.removeEventListener('pageshow', revisar);
    });
    // Tras crearse: al recargar una página que ya pasó el plazo, la sesión se cierra enseguida
    queueMicrotask(revisar);
  }

  private revisar(): void {
    const s = this.sesion.actual();
    if (!s) {
      // Cerrada por otra vía (la rechazó el servidor o la persona salió): el aviso no queda sobre el ingreso
      this.aviso.set(false);
      return;
    }
    const quieta = Date.now() - this.sesion.ultimoUso;
    if (quieta >= INACTIVIDAD_MS) {
      // Un envío ya hecho (un pago, un documento) se deja terminar
      if (this.sesion.envios > 0) return;
      this.aviso.set(false);
      this.api.salir();
      this.sesion.cerrar();
      void this.router.navigate(['/ingreso'], { queryParams: { inactiva: 1 } });
      return;
    }
    if (!this.sesion.token()) {
      if (this.sesion.envios > 0) return;
      this.aviso.set(false);
      this.sesion.cerrar();
      void this.router.navigate(['/ingreso'], { queryParams: { vencida: 1 } });
      return;
    }
    const avisa = quieta >= INACTIVIDAD_MS - AVISO_MS;
    if (avisa && !this.aviso()) this.mostrar();
    else if (!avisa && this.aviso()) this.ocultar();
    if (
      s.dura &&
      this.sesion.ultimoUso > s.expira - s.dura &&
      s.expira - Date.now() < s.dura / 2 &&
      Date.now() - this.renovada > 10_000
    ) {
      this.renovada = Date.now();
      this.api
        .post<{ token: string; expiraEn: number }>('/auth/renovar')
        .then((r) => this.sesion.renovar(s.token, r.token, r.expiraEn))
        .catch(() => undefined); // se reintenta; si ya no vale, el interceptor lleva al ingreso
    }
  }

  protected seguir(): void {
    this.revisar();
    if (!this.sesion.token()) return;
    this.sesion.usar();
    this.revisar(); // cierra el aviso y renueva ya: al token le puede quedar menos de un segundo
  }

  private mostrar(): void {
    this.previo = document.activeElement as HTMLElement | null;
    this.aviso.set(true);
    afterNextRender(() => this.boton()?.nativeElement.focus(), { injector: this.injector });
  }

  private ocultar(): void {
    this.aviso.set(false);
    this.previo?.focus();
  }
}

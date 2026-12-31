import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, Sesion, mensajeError } from '../nucleo/api';
import { Icono } from '../ui/icono';
import { MarcoAcceso } from '../ui/marco-acceso';
import { reglasClave } from './restablecer';

/** Cambio de clave con la sesión abierta. Al guardar se cierra la sesión y se vuelve a ingresar. */
@Component({
  selector: 'pjl-cambiar-clave',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Icono, MarcoAcceso],
  template: `
    <pjl-marco-acceso>
      <h1>Cambiar clave</h1>
      <p class="suave">
        {{
          obligatorio
            ? 'Tu clave venció o es provisional. Cámbiala para seguir usando LorenteScore.'
            : 'Elige una clave que no uses en otros sitios.'
        }}
        Al guardarla se cierra la sesión y vuelves a ingresar.
      </p>
      <form (ngSubmit)="guardar()" class="campos" novalidate>
        <div class="campo">
          <label for="claveActual">Clave actual</label>
          <input
            id="claveActual"
            name="claveActual"
            type="password"
            class="entrada"
            autocomplete="current-password"
            [(ngModel)]="actual"
          />
        </div>
        <div class="campo">
          <label for="claveNueva">Nueva clave</label>
          <input
            id="claveNueva"
            name="claveNueva"
            type="password"
            class="entrada"
            autocomplete="new-password"
            [(ngModel)]="nueva"
            aria-describedby="reglas"
          />
        </div>
        <div class="campo">
          <label for="repetir">Repite la clave</label>
          <input
            id="repetir"
            name="repetir"
            type="password"
            class="entrada"
            autocomplete="new-password"
            [(ngModel)]="repetir"
          />
        </div>
        <p id="reglas" class="suave">
          Al menos 10 caracteres, con letras y números, y sin tu usuario.
        </p>
        @if (error()) {
          <p class="error" role="alert">{{ error() }}</p>
        }
        <button class="btn btn-primario btn-grande" type="submit" [disabled]="guardando()">
          @if (guardando()) {
            <span class="giro" aria-hidden="true"></span> Guardando…
          } @else {
            <pjl-icono nombre="llave" [tam]="18" /> Guardar nueva clave
          }
        </button>
      </form>
      @if (obligatorio) {
        <button class="btn btn-fantasma" type="button" (click)="cerrarSesion()">
          Cerrar sesión
        </button>
      } @else {
        <a class="btn btn-fantasma" routerLink="/panel">Volver al panel</a>
      }
    </pjl-marco-acceso>
  `,
  styles: `
    h1 {
      font-size: var(--t-30);
    }
    .campos {
      display: flex;
      flex-direction: column;
      gap: 16px;
      margin: 18px 0 12px;
    }
    .btn-grande {
      width: 100%;
    }
    .error {
      color: var(--peligro-700);
      font-weight: 600;
      font-size: var(--t-13);
    }
  `,
})
export class CambiarClave {
  private readonly api = inject(Api);
  private readonly sesion = inject(Sesion);
  private readonly router = inject(Router);
  protected readonly obligatorio = !!this.sesion.actual()?.debeCambiarClave;
  protected readonly guardando = signal(false);
  protected readonly error = signal<string | null>(null);
  protected actual = '';
  protected nueva = '';
  protected repetir = '';

  protected async guardar(): Promise<void> {
    const usuario = this.sesion.usuario()?.usuario ?? '';
    const pendiente = reglasClave(this.nueva, this.repetir, usuario).find((r) => !r.ok);
    if (!this.actual) {
      this.error.set('Escribe tu clave actual.');
      return;
    }
    if (pendiente) {
      this.error.set(`Revisa la clave: ${pendiente.texto.toLowerCase()}.`);
      return;
    }
    this.guardando.set(true);
    this.error.set(null);
    try {
      const r = await this.api.post<{ token: string; expiraEn: number }>('/auth/clave', {
        claveActual: this.actual,
        claveNueva: this.nueva,
      });
      // El token anterior ya no vale: se cierra en el servidor con el que acaba de entregar
      const anterior = this.sesion.actual()?.token; // pudo renovarse o vencer mientras respondía
      if (anterior) this.sesion.renovar(anterior, r.token, r.expiraEn);
      this.cerrarSesion({ cambiada: 1, cuenta: usuario });
    } catch (e) {
      this.error.set(mensajeError(e));
    } finally {
      this.guardando.set(false);
    }
  }

  /** Los borradores se conservan, como al vencer la sesión: la misma persona vuelve a ingresar. */
  protected cerrarSesion(queryParams?: Record<string, string | number>): void {
    this.api.salir();
    this.sesion.cerrar();
    void this.router.navigate(['/ingreso'], { queryParams });
  }
}

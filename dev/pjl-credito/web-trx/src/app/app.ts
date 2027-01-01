import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { GuardiaSesion } from './nucleo/inactividad';
import { Recarga } from './nucleo/recarga';

@Component({
  selector: 'app-root',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, GuardiaSesion],
  // Fuera del panel también hay sesión: la vigilancia cubre todas las rutas
  template: `
    @if (recarga.pendiente(); as url) {
      <div class="aviso-recarga" role="alert">
        <p>
          <strong>No pudimos abrir esta pantalla.</strong> Revisa tu conexión. Si acabamos de
          actualizar LorenteScore, vuelve a cargar la página.
        </p>
        <button type="button" class="btn btn-primario" (click)="recarga.abrir(url)">
          Volver a cargar
        </button>
      </div>
    }
    <router-outlet /><pjl-guardia-sesion />
  `,
  styles: `
    .aviso-recarga {
      position: fixed;
      inset: auto 16px 16px;
      z-index: 80;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 12px;
      max-width: 560px;
      margin: 0 auto;
      padding: 16px;
      border-radius: var(--r-10);
      background: var(--superficie);
      box-shadow: var(--sombra-3);
    }
    p {
      flex: 1 1 260px;
      margin: 0;
    }
  `,
})
export class App {
  protected readonly recarga = inject(Recarga);
}

import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { GuardiaSesion } from './nucleo/inactividad';

@Component({
  selector: 'app-root',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, GuardiaSesion],
  // Fuera del panel también hay sesión: la vigilancia cubre todas las rutas
  template: '<router-outlet /><pjl-guardia-sesion />',
})
export class App {}

import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, mensajeError } from '../nucleo/api';
import type { TipoPedido } from '../nucleo/contratos';
import { Avisos, FORMATOS } from '../nucleo/formato';

const TIPOS: TipoPedido[] = [
  'ACCESO',
  'RECTIFICACION',
  'ELIMINACION',
  'OPOSICION',
  'PORTABILIDAD',
  'IMPUGNACION',
];
const CON_MOTIVO: TipoPedido[] = ['RECTIFICACION', 'OPOSICION', 'IMPUGNACION'];

/** Pedido sobre sus datos que el socio presenta firmado en la agencia. */
@Component({
  selector: 'pjl-registro-pedido',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, ...FORMATOS],
  template: `
    <form class="formulario" (ngSubmit)="registrar()">
      <div class="campo c4">
        <label for="tipo-pedido">Tipo de pedido</label>
        <select id="tipo-pedido" class="entrada" name="tipo" [(ngModel)]="tipo">
          @for (t of tipos; track t) {
            @if (t !== 'IMPUGNACION' || rechazada()) {
              <option [value]="t">{{ t | etiqueta }}</option>
            }
          }
        </select>
      </div>
      <div class="campo c8">
        <label for="respaldo-pedido">Respaldo firmado (número o nombre del documento)</label>
        <input
          id="respaldo-pedido"
          class="entrada"
          name="respaldo"
          maxlength="120"
          [(ngModel)]="respaldo"
        />
      </div>
      <div class="campo c12">
        <label for="motivo-pedido">Motivo del socio{{ exigeMotivo() ? '' : ' (opcional)' }}</label>
        <textarea
          id="motivo-pedido"
          class="entrada"
          name="motivo"
          rows="2"
          maxlength="1000"
          [(ngModel)]="motivo"
        ></textarea>
      </div>
      @if (error()) {
        <p class="aviso-error c12" role="alert">{{ error() }}</p>
      }
      <div class="c12 acciones">
        <button class="btn" type="submit" [disabled]="enviando()">Registrar pedido</button>
      </div>
    </form>
  `,
})
export class RegistroPedido {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  readonly idSocio = input.required<number>();
  /** Solicitud rechazada que el socio puede pedir que revise una persona. */
  readonly rechazada = input<number | null>(null);
  /** Se registró la revisión de un rechazo: el expediente ya no la admite. */
  readonly registrado = output<void>();
  protected readonly tipos = TIPOS;
  protected readonly enviando = signal(false);
  protected readonly error = signal<string | null>(null);
  protected tipo: TipoPedido = 'ACCESO';
  protected motivo = '';
  protected respaldo = '';

  protected exigeMotivo(): boolean {
    return CON_MOTIVO.includes(this.tipo);
  }

  protected async registrar(): Promise<void> {
    if (this.enviando()) return;
    const motivo = this.motivo.trim();
    const respaldo = this.respaldo.trim();
    if (this.exigeMotivo() && motivo.length < 10) {
      this.error.set('Escribe el motivo del socio (mínimo 10 caracteres).');
      return;
    }
    if (respaldo.length < 5) {
      this.error.set('Escribe el respaldo firmado por el socio (mínimo 5 caracteres).');
      return;
    }
    this.enviando.set(true);
    this.error.set(null);
    try {
      await this.api.post('/pedidos-titular', {
        idSocio: this.idSocio(),
        tipo: this.tipo,
        ...(this.tipo === 'IMPUGNACION' ? { idSolicitud: this.rechazada() } : {}),
        ...(motivo ? { motivo } : {}),
        respaldo,
      });
      this.motivo = this.respaldo = '';
      this.avisos.mostrar(
        'Pedido registrado. El socio recibe la respuesta en un plazo de 15 días.',
      );
      if (this.tipo === 'IMPUGNACION') {
        this.tipo = 'ACCESO';
        this.registrado.emit();
      }
    } catch (e) {
      this.error.set(mensajeError(e));
    } finally {
      this.enviando.set(false);
    }
  }
}

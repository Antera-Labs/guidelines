import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, Sesion, mensajeError } from '../nucleo/api';
import type { CambioContactoPedido } from '../nucleo/contratos';
import { enfocador } from '../nucleo/foco';
import { Avisos, FORMATOS } from '../nucleo/formato';
import { RegistroPedido } from './registro-pedido';

/** Lo que el socio pide en la agencia, con su expediente abierto: cambiar su contacto, retirar su autorización o un pedido. */
@Component({
  selector: 'pjl-tramites-socio',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RegistroPedido, ...FORMATOS],
  template: `
    <h3>Trámites del socio</h3>

    <h4>Cambiar el celular o el correo</h4>
    @if (cambio(); as c) {
      <form class="formulario" (ngSubmit)="confirmar(c)">
        <p class="c12" role="status">
          Enviamos un código a {{ c.enviadoA }}. Vence el {{ c.expira | fecha: true }}. Pídeselo al
          socio.
        </p>
        <div class="campo c4">
          <label for="codigo-contacto">Código de 6 dígitos</label>
          <input
            id="codigo-contacto"
            class="entrada num"
            name="codigo"
            inputmode="numeric"
            autocomplete="off"
            maxlength="6"
            [(ngModel)]="codigo"
          />
        </div>
        @if (errorContacto()) {
          <p class="aviso-error c12" role="alert">{{ errorContacto() }}</p>
        }
        <div class="c12 acciones">
          <button class="btn btn-primario" type="submit" [disabled]="enviando()">
            Confirmar cambio
          </button>
          <button class="btn btn-fantasma" type="button" (click)="volverAPedir()">
            Pedir otro código
          </button>
        </div>
      </form>
    } @else if (!correo() && !esJefe) {
      <p class="muted">
        El socio no tiene un correo registrado: el primero lo registra el Jefe de Agencia.
      </p>
    } @else {
      <form class="formulario" (ngSubmit)="pedir()">
        <div class="campo c4">
          <label for="celular-nuevo">Celular nuevo</label>
          <input
            id="celular-nuevo"
            class="entrada num"
            name="celular"
            inputmode="tel"
            autocomplete="off"
            maxlength="10"
            [(ngModel)]="celularNuevo"
          />
        </div>
        <div class="campo c8">
          <label for="correo-nuevo">Correo nuevo</label>
          <input
            id="correo-nuevo"
            class="entrada"
            type="email"
            name="correo"
            autocomplete="off"
            maxlength="120"
            [(ngModel)]="correoNuevo"
          />
        </div>
        @if (!correo()) {
          <div class="campo c12">
            <label for="motivo-contacto">Motivo: cómo comprobaste la identidad del socio</label>
            <input
              id="motivo-contacto"
              class="entrada"
              name="motivo"
              maxlength="300"
              [(ngModel)]="motivo"
            />
          </div>
        }
        <p class="ayuda c12">
          {{
            correo()
              ? 'El código llega al correo que el socio tiene registrado hoy.'
              : 'El socio no tiene un correo registrado: el código llega al correo nuevo.'
          }}
        </p>
        @if (errorContacto()) {
          <p class="aviso-error c12" role="alert">{{ errorContacto() }}</p>
        }
        <div class="c12 acciones">
          <button class="btn" type="submit" [disabled]="enviando()">Enviar código al socio</button>
        </div>
      </form>
    }

    @if (autorizado()) {
      <h4>Retirar la autorización de uso de datos</h4>
      <form class="formulario" (ngSubmit)="pedirRevocacion()">
        <div class="campo c12">
          <label for="respaldo-revocacion"
            >Respaldo firmado por el socio (número o nombre del documento)</label
          >
          <input
            id="respaldo-revocacion"
            class="entrada"
            name="respaldo"
            maxlength="120"
            [readonly]="confirmando()"
            [(ngModel)]="respaldo"
          />
        </div>
        @if (confirmando()) {
          <p id="aviso-revocacion" class="c12" tabindex="-1">
            Las solicitudes en trámite de este socio quedan en pausa. Solo el socio podrá firmar
            otra, desde la app.
          </p>
        }
        @if (errorRevocacion()) {
          <p class="aviso-error c12" role="alert">{{ errorRevocacion() }}</p>
        }
        <div class="c12 acciones">
          @if (confirmando()) {
            <button
              class="btn btn-peligro"
              type="button"
              (click)="revocar()"
              [disabled]="enviando()"
            >
              Sí, revocar
            </button>
            <button class="btn btn-fantasma" type="button" (click)="confirmando.set(false)">
              Cancelar
            </button>
          } @else {
            <button class="btn" type="submit">Revocar la autorización</button>
          }
        </div>
      </form>
    }

    <h4>Registrar un pedido sobre sus datos</h4>
    <pjl-registro-pedido
      [idSocio]="idSocio()"
      [rechazada]="rechazada()"
      (registrado)="cambiado.emit()"
    />
  `,
  styles: `
    h4 {
      margin: 20px 0 10px;
    }
  `,
})
export class TramitesSocio {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  private readonly enfocar = enfocador();
  protected readonly esJefe = inject(Sesion).es('JEFE_AGENCIA');
  readonly expediente = input.required<Record<string, any>>();
  /** El trámite cambió datos del expediente. */
  readonly cambiado = output<void>();
  protected readonly idSocio = computed<number>(() => this.expediente()['idSocio']);
  protected readonly correo = computed<string | null>(
    () => this.expediente()['correoAvisos'] || null,
  );
  protected readonly autorizado = computed(() => !!this.expediente()['autorizacionAbierta']);
  protected readonly rechazada = computed<number | null>(() =>
    this.expediente()['impugnacion']?.disponible ? this.expediente()['idSolicitud'] : null,
  );

  protected readonly enviando = signal(false);
  protected readonly cambio = signal<CambioContactoPedido | null>(null);
  protected readonly errorContacto = signal<string | null>(null);
  protected readonly confirmando = signal(false);
  protected readonly errorRevocacion = signal<string | null>(null);
  protected celularNuevo = '';
  protected correoNuevo = '';
  protected motivo = '';
  protected codigo = '';
  protected respaldo = '';

  private async enviar(error: typeof this.errorContacto, fn: () => Promise<void>): Promise<void> {
    if (this.enviando()) return;
    this.enviando.set(true);
    error.set(null);
    try {
      await fn();
    } catch (e) {
      error.set(mensajeError(e));
    } finally {
      this.enviando.set(false);
    }
  }

  private faltaEnContacto(celular: string, correo: string, motivo: string): string | null {
    if (!celular && !correo) return 'Escribe el correo o el celular nuevo.';
    if (celular && !/^09\d{8}$/.test(celular))
      return 'El celular tiene 10 dígitos y empieza con 09.';
    if (this.correo()) return null;
    if (!correo) return 'Escribe el correo nuevo: ahí llega el código.';
    return motivo.length < 10 ? 'Escribe el motivo (mínimo 10 caracteres).' : null;
  }

  protected async pedir(): Promise<void> {
    const [celular, correo, motivo] = [this.celularNuevo, this.correoNuevo, this.motivo].map((v) =>
      v.trim(),
    );
    const falta = this.faltaEnContacto(celular, correo, motivo);
    if (falta) {
      this.errorContacto.set(falta);
      return;
    }
    await this.enviar(this.errorContacto, async () => {
      this.cambio.set(
        await this.api.post<CambioContactoPedido>(`/socios/${this.idSocio()}/contacto`, {
          ...(correo ? { correo } : {}),
          ...(celular ? { celular } : {}),
          ...(this.correo() ? {} : { motivo }),
        }),
      );
      this.codigo = '';
      this.enfocar('#codigo-contacto');
    });
  }

  protected volverAPedir(): void {
    this.cambio.set(null);
    this.errorContacto.set(null);
    this.enfocar('#celular-nuevo');
  }

  protected async confirmar(c: CambioContactoPedido): Promise<void> {
    const codigo = this.codigo.trim();
    if (!/^\d{6}$/.test(codigo)) {
      this.errorContacto.set('El código tiene 6 dígitos.');
      return;
    }
    await this.enviar(this.errorContacto, async () => {
      await this.api.post(`/socios/${this.idSocio()}/contacto/confirmacion`, {
        idCambio: c.idCambio,
        codigo,
      });
      this.cambio.set(null);
      this.celularNuevo = this.correoNuevo = this.motivo = '';
      this.avisos.mostrar('Contacto actualizado.');
      this.cambiado.emit();
    });
  }

  protected pedirRevocacion(): void {
    if (this.confirmando()) return;
    if (this.respaldo.trim().length < 5) {
      this.errorRevocacion.set('Escribe el respaldo firmado por el socio (mínimo 5 caracteres).');
      return;
    }
    this.errorRevocacion.set(null);
    this.confirmando.set(true);
    this.enfocar('#aviso-revocacion');
  }

  protected async revocar(): Promise<void> {
    await this.enviar(this.errorRevocacion, async () => {
      await this.api.post(`/socios/${this.idSocio()}/consentimiento/revocacion`, {
        respaldo: this.respaldo.trim(),
      });
      this.respaldo = '';
      this.confirmando.set(false);
      this.avisos.mostrar('Autorización revocada.');
      this.cambiado.emit();
    });
  }
}

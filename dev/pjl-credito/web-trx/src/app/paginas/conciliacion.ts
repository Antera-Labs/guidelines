import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
  inject,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, Sesion, mensajeError } from '../nucleo/api';
import { Avisos, FORMATOS } from '../nucleo/formato';
import { Icono } from '../ui/icono';

type Mapa = Record<string, any>;

interface Lista {
  filas: Mapa[] | null;
  error: string | null;
}
const CARGANDO: Lista = { filas: null, error: null };

/** Lo que quedó a medias con el core (operaciones sin confirmar) y con el ESB (mensajes fallidos). */
@Component({
  selector: 'pjl-conciliacion',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Icono, ...FORMATOS],
  template: `
    <div class="pagina">
      <header class="cabecera">
        <div>
          <h1>Conciliación</h1>
        </div>
        <div class="acciones">
          <button class="btn" type="button" (click)="cargar()">
            <pjl-icono nombre="refrescar" [tam]="17" /> Actualizar
          </button>
        </div>
      </header>

      <section class="panel" aria-labelledby="t-operaciones">
        <div class="panel-cab">
          <h2 id="t-operaciones">Operaciones por confirmar con el core</h2>
        </div>
        @if (operaciones().error; as error) {
          <div class="aviso-error" role="alert">{{ error }}</div>
          <button class="btn" type="button" (click)="cargarOperaciones()">Reintentar</button>
        } @else if (operaciones().filas; as filas) {
          @if (filas.length) {
            <div class="tabla-marco" tabindex="0" role="region" aria-labelledby="t-operaciones">
              <table class="tabla">
                <thead>
                  <tr>
                    <th class="num">N.º</th>
                    <th>Tipo</th>
                    <th>Solicitud o crédito</th>
                    <th>Cuenta</th>
                    <th class="num">Monto</th>
                    <th>Estado</th>
                    <th class="num">Intentos</th>
                    <th>Creada</th>
                    <th>Actualizada</th>
                  </tr>
                </thead>
                <tbody>
                  @for (o of filas; track o['idOperacion']) {
                    <tr>
                      <td class="num">{{ o['idOperacion'] }}</td>
                      <td>{{ o['tipo'] | etiqueta }}</td>
                      <td>
                        @if (o['idCredito']) {
                          <a [routerLink]="['/cartera', o['idCredito']]"
                            >Crédito {{ o['idCredito'] }}</a
                          >
                        } @else if (o['idSolicitud']) {
                          <a [routerLink]="['/solicitudes', o['idSolicitud']]"
                            >Solicitud {{ o['idSolicitud'] }}</a
                          >
                        } @else {
                          —
                        }
                      </td>
                      <td class="num">{{ o['cuenta'] ? '•••• ' + o['cuenta'].slice(-4) : '—' }}</td>
                      <td class="num">{{ o['monto'] | dinero }}</td>
                      <td>
                        <span class="insignia aviso">{{ o['estado'] | etiqueta }}</span>
                      </td>
                      <td class="num">{{ o['intentos'] }}</td>
                      <td>{{ o['creada'] | fecha: true }}</td>
                      <td>{{ o['actualizada'] | fecha: true }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <div class="vacio"><strong>No hay operaciones por confirmar</strong></div>
          }
        } @else {
          <div class="esqueleto" [style.height.px]="120" role="status" aria-label="Cargando"></div>
        }
      </section>

      @if (reenvia) {
        <section class="panel" aria-labelledby="t-mensajes">
          <div class="panel-cab"><h2 id="t-mensajes">Mensajes fallidos</h2></div>
          @if (mensajes().error; as error) {
            <div class="aviso-error" role="alert">{{ error }}</div>
            <button class="btn" type="button" (click)="cargarMensajes()">Reintentar</button>
          } @else if (mensajes().filas; as filas) {
            @if (filas.length) {
              <div class="tabla-marco" tabindex="0" role="region" aria-labelledby="t-mensajes">
                <table class="tabla">
                  <thead>
                    <tr>
                      <th class="num">N.º</th>
                      <th>Tipo</th>
                      <th>Referencia</th>
                      <th class="num">Intentos</th>
                      <th>Último error</th>
                      <th>Creado</th>
                      <th><span class="sr-only">Acción</span></th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (m of filas; track m['idMensaje']) {
                      <tr>
                        <td class="num">{{ m['idMensaje'] }}</td>
                        <td>{{ m['tipo'] | etiqueta }}</td>
                        <td>{{ m['claveAgregado'] }}</td>
                        <td class="num">{{ m['intentos'] }}</td>
                        <td>{{ m['ultimoError'] }}</td>
                        <td>{{ m['creado'] | fecha: true }}</td>
                        <td>
                          <button
                            class="btn btn-chico"
                            type="button"
                            [id]="'reenviar-' + m['idMensaje']"
                            [attr.aria-label]="'Reenviar el mensaje ' + m['idMensaje']"
                            (click)="elegir(m['idMensaje'])"
                          >
                            Reenviar
                          </button>
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            } @else {
              <div class="vacio"><strong>No hay mensajes fallidos</strong></div>
            }
            @if (elegido(); as id) {
              <form class="panel-cuerpo formulario" (ngSubmit)="reenviar(id)">
                <div class="campo c12">
                  <label for="motivo-reenvio">Motivo del reenvío del mensaje {{ id }}</label>
                  <input
                    id="motivo-reenvio"
                    class="entrada"
                    name="motivo"
                    maxlength="300"
                    [(ngModel)]="motivo"
                  />
                </div>
                @if (errorEnvio()) {
                  <p class="aviso-error c12" role="alert">{{ errorEnvio() }}</p>
                }
                <div class="c12 acciones">
                  <button class="btn btn-primario" type="submit" [disabled]="enviando()">
                    Confirmar reenvío
                  </button>
                  <button class="btn btn-fantasma" type="button" (click)="cancelar(id)">
                    Cancelar
                  </button>
                </div>
              </form>
            }
          } @else {
            <div
              class="esqueleto"
              [style.height.px]="120"
              role="status"
              aria-label="Cargando"
            ></div>
          }
        </section>
      }
    </div>
  `,
})
export class Conciliacion implements OnInit {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  private readonly injector = inject(Injector);
  private readonly raiz = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly reenvia = inject(Sesion).es('OPERACIONES');
  protected readonly operaciones = signal<Lista>(CARGANDO);
  protected readonly mensajes = signal<Lista>(CARGANDO);
  protected readonly elegido = signal<number | null>(null);
  protected readonly enviando = signal(false);
  protected readonly errorEnvio = signal<string | null>(null);
  protected motivo = '';

  ngOnInit(): void {
    this.cargar();
  }

  protected cargar(): void {
    void this.cargarOperaciones();
    if (this.reenvia) void this.cargarMensajes();
  }

  protected cargarOperaciones() {
    return this.leer(this.operaciones, () => this.api.get<Mapa[]>('/operaciones-core'));
  }

  protected cargarMensajes() {
    this.elegido.set(null); // la lista cambia: el elegido puede ya no estar
    return this.leer(this.mensajes, () =>
      this.api.get<Mapa[]>('/mensajes-salida', { estado: 'FALLIDO' }),
    );
  }

  private async leer(destino: typeof this.operaciones, pedir: () => Promise<Mapa[]>) {
    destino.set(CARGANDO);
    try {
      destino.set({ filas: await pedir(), error: null });
    } catch (e) {
      destino.set({ filas: null, error: mensajeError(e) });
    }
  }

  protected elegir(id: number): void {
    this.motivo = '';
    this.errorEnvio.set(null);
    this.elegido.set(id);
    this.enfocar('#motivo-reenvio');
  }

  protected cancelar(id: number): void {
    this.elegido.set(null);
    this.enfocar(`#reenviar-${id}`);
  }

  private enfocar(selector: string): void {
    afterNextRender(() => this.raiz.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }

  protected async reenviar(id: number): Promise<void> {
    const motivo = this.motivo.trim();
    if (motivo.length < 10) {
      this.errorEnvio.set('Escribe el motivo del reenvío (mínimo 10 caracteres).');
      return;
    }
    this.enviando.set(true);
    this.errorEnvio.set(null);
    try {
      await this.api.post(`/mensajes-salida/${id}/reenvio`, { motivo });
      this.elegido.set(null);
      this.avisos.mostrar('Mensaje puesto de nuevo en la cola de envío.');
      await this.cargarMensajes();
    } catch (e) {
      this.errorEnvio.set(mensajeError(e));
    } finally {
      this.enviando.set(false);
    }
  }
}

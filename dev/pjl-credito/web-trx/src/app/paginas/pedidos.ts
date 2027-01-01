import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, LEE_PEDIDOS, Sesion, mensajeError } from '../nucleo/api';
import type { PedidoTitular } from '../nucleo/contratos';
import { enfocador } from '../nucleo/foco';
import { Avisos, FORMATOS } from '../nucleo/formato';
import { RegistroPedido } from '../ui/registro-pedido';

/** Pedidos de los socios sobre sus datos personales: se registran en la agencia y los responde una persona. */
@Component({
  selector: 'pjl-pedidos',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, RegistroPedido, ...FORMATOS],
  template: `
    <div class="pagina">
      <header class="cabecera">
        <div><h1>Pedidos del titular</h1></div>
      </header>

      @if (busca) {
        <section class="panel" aria-labelledby="t-registro">
          <div class="panel-cab"><h2 id="t-registro">Registrar un pedido en la agencia</h2></div>
          <div class="panel-cuerpo">
            <form class="formulario" (ngSubmit)="buscar()">
              <div class="campo c4">
                <label for="cedula-pedido">Cédula del socio</label>
                <input
                  id="cedula-pedido"
                  class="entrada num"
                  name="cedula"
                  inputmode="numeric"
                  autocomplete="off"
                  maxlength="10"
                  [(ngModel)]="cedula"
                  (ngModelChange)="socio.set(null)"
                />
              </div>
              @if (errorSocio()) {
                <p class="aviso-error c12" role="alert">{{ errorSocio() }}</p>
              }
              <div class="c12 acciones">
                <button class="btn" type="submit" [disabled]="buscando()">Buscar socio</button>
              </div>
            </form>
            @if (socio(); as s) {
              <h3 id="t-socio" class="socio" tabindex="-1">{{ s.nombre }}</h3>
              <pjl-registro-pedido [idSocio]="s.idSocio" />
              <p class="suave">
                La revisión de una solicitud rechazada se registra desde su expediente.
              </p>
            }
          </div>
        </section>
      }

      @if (elegido(); as p) {
        <section class="panel" aria-labelledby="t-respuesta">
          <div class="panel-cab">
            <h2 id="t-respuesta" tabindex="-1">{{ p.tipo | etiqueta }} · {{ p.socio }}</h2>
          </div>
          <form class="panel-cuerpo formulario" (ngSubmit)="responder(p)">
            <p class="c12">{{ p.motivo || 'El socio no indicó un motivo.' }}</p>
            @if (p.tipo === 'IMPUGNACION') {
              <p class="c12 muted">
                Si aceptas, la <a [routerLink]="['/solicitudes', p.idSolicitud]">solicitud</a>
                vuelve al comité, que decide de nuevo.
              </p>
            } @else if (p.tipo === 'ELIMINACION') {
              <p class="c12 muted">Aceptar una eliminación no se puede deshacer.</p>
            }
            <div class="campo c4">
              <label for="resultado">Resultado</label>
              <select id="resultado" class="entrada" name="resultado" [(ngModel)]="resultado">
                <option value="NEGADO">Negar</option>
                <option value="ACEPTADO">Aceptar</option>
              </select>
            </div>
            <div class="campo c12">
              <label for="respuesta">Respuesta para el socio</label>
              <textarea
                id="respuesta"
                class="entrada"
                name="respuesta"
                rows="3"
                maxlength="1000"
                [(ngModel)]="respuesta"
              ></textarea>
            </div>
            @if (errorEnvio()) {
              <p class="aviso-error c12" role="alert">{{ errorEnvio() }}</p>
            }
            <div class="c12 acciones">
              <button class="btn btn-primario" type="submit" [disabled]="enviando()">
                Enviar respuesta
              </button>
              <button class="btn btn-fantasma" type="button" (click)="cancelar(p)">Cancelar</button>
            </div>
          </form>
        </section>
      }

      @if (lee) {
        @if (rol === 'JEFE_AGENCIA') {
          <p class="suave">Para registrar un pedido en la agencia, abre el expediente del socio.</p>
        }
        <div class="chips" role="group" aria-label="Filtrar por estado">
          <button
            type="button"
            class="chip"
            [attr.aria-pressed]="estado() === 'RECIBIDO'"
            (click)="ver('RECIBIDO')"
          >
            Pendientes
          </button>
          <button
            type="button"
            class="chip"
            [attr.aria-pressed]="estado() === 'RESUELTO'"
            (click)="ver('RESUELTO')"
          >
            Respondidos
          </button>
        </div>
        <section class="panel" aria-label="Lista de pedidos">
          @if (error(); as e) {
            <div class="aviso-error" role="alert">{{ e }}</div>
            <button class="btn" type="button" (click)="cargar()">Reintentar</button>
          } @else if (pedidos(); as lista) {
            @if (lista.length) {
              <div class="tabla-marco" tabindex="0" role="region" aria-label="Tabla de pedidos">
                <table class="tabla">
                  <thead>
                    <tr>
                      <th>Pedido</th>
                      <th>Socio</th>
                      <th>Agencia</th>
                      <th>Recibido</th>
                      <th>Plazo</th>
                      <th>Respuesta</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (p of lista; track p.idPedido) {
                      <tr>
                        <td>{{ p.tipo | etiqueta }}</td>
                        <td>{{ p.socio }}</td>
                        <td>{{ p.agencia }}</td>
                        <td>{{ p.fechaPedido | fecha: true }}</td>
                        <td>
                          {{ p.fechaLimite | fecha }}
                          @if (p.estado === 'RECIBIDO') {
                            <span class="insignia" [class]="'insignia ' + urgencia(p)">{{
                              plazo(p)
                            }}</span>
                          }
                        </td>
                        <td>
                          @if (p.estado === 'RESUELTO') {
                            <strong>{{ p.resultado | etiqueta }}</strong> · {{ p.respuesta }}
                          } @else if (responde(p)) {
                            <button
                              class="btn btn-chico"
                              type="button"
                              [id]="'responder-' + p.idPedido"
                              [attr.aria-label]="'Responder el pedido de ' + p.socio"
                              (click)="elegir(p)"
                            >
                              Responder
                            </button>
                          } @else {
                            <span class="muted">{{
                              p.tipo === 'IMPUGNACION'
                                ? 'Lo responde el comité'
                                : 'Lo responde Cumplimiento'
                            }}</span>
                          }
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            } @else {
              <div class="vacio"><strong>No hay pedidos en este estado</strong></div>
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
  styles: `
    .socio {
      margin: 20px 0 12px;
    }
  `,
})
export class Pedidos implements OnInit {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  private readonly sesion = inject(Sesion);
  private readonly enfocar = enfocador();
  protected readonly rol = this.sesion.usuario()?.rol;
  protected readonly lee = this.sesion.actua(...LEE_PEDIDOS);
  /** El asesor registra por cédula; el Jefe de Agencia, desde el expediente. */
  protected readonly busca = this.sesion.es('ASESOR');

  protected readonly estado = signal<PedidoTitular['estado']>('RECIBIDO');
  protected readonly pedidos = signal<PedidoTitular[] | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly elegido = signal<PedidoTitular | null>(null);
  protected readonly enviando = signal(false);
  protected readonly errorEnvio = signal<string | null>(null);
  // Negar es el valor inicial: aceptar una eliminación no se puede deshacer
  protected resultado: 'ACEPTADO' | 'NEGADO' = 'NEGADO';
  protected respuesta = '';

  protected cedula = '';
  protected readonly socio = signal<{ idSocio: number; nombre: string } | null>(null);
  protected readonly buscando = signal(false);
  protected readonly errorSocio = signal<string | null>(null);
  private busqueda = 0;

  ngOnInit(): void {
    if (this.lee) void this.cargar();
  }

  protected ver(estado: PedidoTitular['estado']): void {
    this.estado.set(estado);
    void this.cargar();
  }

  protected async cargar(): Promise<void> {
    const estado = this.estado();
    this.elegido.set(null); // la lista cambia: el elegido puede ya no estar
    this.pedidos.set(null);
    this.error.set(null);
    try {
      const lista = await this.api.get<PedidoTitular[]>('/pedidos-titular', { estado });
      if (estado === this.estado()) this.pedidos.set(lista);
    } catch (e) {
      if (estado === this.estado()) this.error.set(mensajeError(e));
    }
  }

  /** El comité revisa los rechazos; Cumplimiento responde lo demás. */
  protected responde(p: PedidoTitular): boolean {
    return this.sesion.es(p.tipo === 'IMPUGNACION' ? 'COMITE' : 'CUMPLIMIENTO');
  }

  protected plazo(p: PedidoTitular): string {
    const dias = p.diasRestantes ?? 0;
    if (dias === 0) return 'Vence hoy';
    const cuantos = Math.abs(dias) === 1 ? '1 día' : `${Math.abs(dias)} días`;
    return dias < 0 ? `Venció hace ${cuantos}` : `${dias === 1 ? 'Queda' : 'Quedan'} ${cuantos}`;
  }

  protected urgencia(p: PedidoTitular): string {
    const dias = p.diasRestantes ?? 0;
    return dias < 0 ? 'peligro' : dias <= 3 ? 'aviso' : 'neutro';
  }

  protected elegir(p: PedidoTitular): void {
    this.resultado = 'NEGADO';
    this.respuesta = '';
    this.errorEnvio.set(null);
    this.elegido.set(p);
    this.enfocar('#t-respuesta');
  }

  protected cancelar(p: PedidoTitular): void {
    this.elegido.set(null);
    this.enfocar(`#responder-${p.idPedido}`);
  }

  protected async responder(p: PedidoTitular): Promise<void> {
    const respuesta = this.respuesta.trim();
    if (this.enviando()) return;
    if (respuesta.length < 10) {
      this.errorEnvio.set('Escribe la respuesta para el socio. Mínimo 10 caracteres.');
      return;
    }
    this.enviando.set(true);
    this.errorEnvio.set(null);
    try {
      await this.api.put(`/pedidos-titular/${p.idPedido}/respuesta`, {
        resultado: this.resultado,
        respuesta,
      });
      this.avisos.mostrar('Respuesta enviada al socio.');
      await this.cargar();
    } catch (e) {
      this.errorEnvio.set(mensajeError(e));
    } finally {
      this.enviando.set(false);
    }
  }

  protected async buscar(): Promise<void> {
    const cedula = this.cedula.trim();
    this.socio.set(null);
    this.errorSocio.set(null);
    if (!/^\d{10}$/.test(cedula)) {
      this.errorSocio.set('Escribe la cédula de 10 dígitos.');
      return;
    }
    const turno = ++this.busqueda;
    this.buscando.set(true);
    try {
      const { core, ficha } = await this.api.get<Record<string, any>>(`/core/socios/${cedula}`);
      // Cambió la cédula o hay otra búsqueda mientras llegaba
      if (turno !== this.busqueda || cedula !== this.cedula.trim()) return;
      if (!ficha?.idSocio) {
        this.errorSocio.set('El socio todavía no tiene una ficha en este sistema.');
        return;
      }
      const nombre =
        ficha.nombresCompletos ??
        [core?.nombres ?? ficha.nombres, core?.apellidos ?? ficha.apellidoPaterno].join(' ');
      this.socio.set({ idSocio: ficha.idSocio, nombre });
      this.enfocar('#t-socio');
    } catch (e) {
      if (turno === this.busqueda) this.errorSocio.set(mensajeError(e));
    } finally {
      if (turno === this.busqueda) this.buscando.set(false);
    }
  }
}

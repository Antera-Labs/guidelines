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
import { Recaudo } from '../nucleo/contratos';
import { Avisos, FORMATOS } from '../nucleo/formato';
import { Icono } from '../ui/icono';

type Accion = 'confirmacion' | 'rechazo';
const ESTADOS: { valor: Recaudo['estado']; texto: string }[] = [
  { valor: 'PROPUESTO', texto: 'Por confirmar' },
  { valor: 'CONFIRMADO', texto: 'Confirmados' },
  { valor: 'RECHAZADO', texto: 'Rechazados' },
];

/** Dinero recibido por los gestores de cobranza: Operaciones lo confirma o lo rechaza; el gestor sigue los suyos. */
@Component({
  selector: 'pjl-recaudos',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Icono, ...FORMATOS],
  template: `
    <div class="pagina">
      <header class="cabecera">
        <div><h1>Recaudos de cobranza</h1></div>
        <div class="acciones">
          <button class="btn" type="button" (click)="cargar()">
            <pjl-icono nombre="refrescar" [tam]="17" /> Actualizar
          </button>
        </div>
      </header>

      <div class="chips" role="group" aria-label="Filtrar por estado">
        @for (e of estados; track e.valor) {
          <button
            type="button"
            class="chip"
            [attr.aria-pressed]="estado() === e.valor"
            (click)="ver(e.valor)"
          >
            {{ e.texto }}
          </button>
        }
      </div>

      @if (elegido(); as x) {
        <section class="panel" aria-labelledby="t-resolver">
          <div class="panel-cab">
            <h2 id="t-resolver" tabindex="-1">
              {{ x.accion === 'rechazo' ? 'Rechazar' : 'Confirmar' }} el comprobante
              {{ x.recaudo.comprobante }}
            </h2>
          </div>
          <form class="panel-cuerpo formulario" (ngSubmit)="resolver()">
            @if (x.accion === 'rechazo') {
              <div class="campo c12">
                <label for="motivo-recaudo">Motivo del rechazo</label>
                <input
                  id="motivo-recaudo"
                  class="entrada"
                  name="motivo"
                  maxlength="300"
                  [(ngModel)]="motivo"
                />
              </div>
            } @else {
              <p class="c12">
                Se registrará un pago de {{ x.recaudo.monto | dinero }} en el crédito
                {{ x.recaudo.idCredito }}. Compara antes el comprobante con el dinero recibido.
              </p>
            }
            @if (errorEnvio()) {
              <p class="aviso-error c12" role="alert">{{ errorEnvio() }}</p>
            }
            <div class="c12 acciones">
              <button
                class="btn"
                [class.btn-peligro]="x.accion === 'rechazo'"
                [class.btn-primario]="x.accion === 'confirmacion'"
                type="submit"
                [disabled]="enviando()"
              >
                {{ x.accion === 'rechazo' ? 'Rechazar recaudo' : 'Sí, confirmar' }}
              </button>
              <button class="btn btn-fantasma" type="button" (click)="cancelar()">Cancelar</button>
            </div>
          </form>
        </section>
      }

      <section class="panel" aria-label="Lista de recaudos">
        @if (error(); as e) {
          <div class="aviso-error" role="alert">{{ e }}</div>
          <button class="btn" type="button" (click)="cargar()">Reintentar</button>
        } @else if (filas(); as lista) {
          @if (lista.length) {
            <div class="tabla-marco" tabindex="0" role="region" aria-label="Tabla de recaudos">
              <table class="tabla">
                <thead>
                  <tr>
                    <th>Comprobante</th>
                    <th>Crédito</th>
                    <th class="num">Monto</th>
                    <th>Gestor</th>
                    <th>Fecha</th>
                    @if (estado() === 'RECHAZADO') {
                      <th>Motivo</th>
                    }
                    @if (resuelve && estado() === 'PROPUESTO') {
                      <th><span class="sr-only">Acciones</span></th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (r of lista; track r.idRecaudo) {
                    <tr>
                      <td>{{ r.comprobante }}</td>
                      <td>
                        <a [routerLink]="['/cartera', r.idCredito]">Crédito {{ r.idCredito }}</a>
                      </td>
                      <td class="num">{{ r.monto | dinero }}</td>
                      <td>{{ r.propuestoPor }}</td>
                      <td>{{ r.fecha | fecha: true }}</td>
                      @if (estado() === 'RECHAZADO') {
                        <td>{{ r.motivo }}</td>
                      }
                      @if (resuelve && estado() === 'PROPUESTO') {
                        <td>
                          <div class="acciones">
                            <button
                              class="btn btn-chico"
                              type="button"
                              [id]="'confirmacion-' + r.idRecaudo"
                              [attr.aria-label]="'Confirmar el recaudo ' + r.comprobante"
                              (click)="elegir(r, 'confirmacion')"
                            >
                              Confirmar
                            </button>
                            <button
                              class="btn btn-chico btn-fantasma"
                              type="button"
                              [id]="'rechazo-' + r.idRecaudo"
                              [attr.aria-label]="'Rechazar el recaudo ' + r.comprobante"
                              (click)="elegir(r, 'rechazo')"
                            >
                              Rechazar
                            </button>
                          </div>
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <div class="vacio"><strong>No hay recaudos en este estado</strong></div>
          }
        } @else {
          <div class="esqueleto" style="height: 120px" role="status" aria-label="Cargando"></div>
        }
      </section>
    </div>
  `,
})
export class Recaudos implements OnInit {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  private readonly injector = inject(Injector);
  private readonly raiz = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly resuelve = inject(Sesion).es('OPERACIONES');
  protected readonly estados = ESTADOS;
  protected readonly estado = signal<Recaudo['estado']>('PROPUESTO');
  protected readonly filas = signal<Recaudo[] | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly elegido = signal<{ recaudo: Recaudo; accion: Accion } | null>(null);
  protected readonly enviando = signal(false);
  protected readonly errorEnvio = signal<string | null>(null);
  protected motivo = '';

  ngOnInit(): void {
    void this.cargar();
  }

  protected ver(estado: Recaudo['estado']): void {
    this.estado.set(estado);
    void this.cargar();
  }

  protected async cargar(): Promise<void> {
    const estado = this.estado();
    this.elegido.set(null); // la lista cambia: el elegido puede ya no estar
    this.filas.set(null);
    this.error.set(null);
    try {
      const filas = await this.api.get<Recaudo[]>('/recaudos', { estado });
      if (estado === this.estado()) this.filas.set(filas);
    } catch (e) {
      if (estado === this.estado()) this.error.set(mensajeError(e));
    }
  }

  protected elegir(recaudo: Recaudo, accion: Accion): void {
    this.motivo = '';
    this.errorEnvio.set(null);
    this.elegido.set({ recaudo, accion });
    this.enfocar(accion === 'rechazo' ? '#motivo-recaudo' : '#t-resolver');
  }

  protected cancelar(): void {
    const x = this.elegido();
    this.elegido.set(null);
    if (x) this.enfocar(`#${x.accion}-${x.recaudo.idRecaudo}`);
  }

  private enfocar(selector: string): void {
    afterNextRender(() => this.raiz.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }

  protected async resolver(): Promise<void> {
    const x = this.elegido();
    if (!x || this.enviando()) return;
    const motivo = this.motivo.trim();
    const rechaza = x.accion === 'rechazo';
    if (rechaza && motivo.length < 10) {
      this.errorEnvio.set('Escribe el motivo del rechazo (mínimo 10 caracteres).');
      return;
    }
    this.enviando.set(true);
    this.errorEnvio.set(null);
    try {
      await this.api.post(
        `/recaudos/${x.recaudo.idRecaudo}/${x.accion}`,
        rechaza ? { motivo } : {},
      );
      this.avisos.mostrar(
        rechaza
          ? 'Recaudo rechazado. El gestor ve el motivo en su lista.'
          : 'Recaudo confirmado y aplicado al crédito.',
      );
      await this.cargar();
    } catch (e) {
      this.errorEnvio.set(mensajeError(e));
    } finally {
      this.enviando.set(false);
    }
  }
}

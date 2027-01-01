import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, Sesion, mensajeError } from '../nucleo/api';
import { FORMATOS } from '../nucleo/formato';
import { Riesgo } from '../ui/etapas';

type Mapa = Record<string, any>;

@Component({
  selector: 'pjl-provisiones',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, Riesgo, ...FORMATOS],
  template: `
    <div class="pagina">
      <header class="cabecera">
        <div>
          <h1>Pérdida esperada de la cartera</h1>
        </div>
        <div class="acciones">
          @if (datos(); as d) {
            <label class="campo"
              ><span class="sr-only">Período</span>
              <select
                class="entrada"
                [ngModel]="d['periodo']"
                (ngModelChange)="cargar($event)"
                name="periodo"
              >
                @for (p of d['periodos']; track p) {
                  <option [value]="p">{{ p }}</option>
                }
              </select>
            </label>
          }
        </div>
      </header>
      <p class="suave intro">
        El programador calcula las provisiones del mes al cierre diario (CU-6.3, PKG_CREDITO).
        Pérdida esperada = PD × LGD × EAD. La PD sale de la categoría por días de mora (A 2 %, B 8
        %, C 25 %, D 60 %, E 100 %), la LGD de la garantía y la EAD del saldo de capital más el
        interés vencido.
      </p>

      @if (error()) {
        <div class="aviso-error" role="alert">{{ error() }}</div>
      }
      @if (datos(); as d) {
        <section class="panel">
          <div class="tabla-marco">
            <table class="tabla">
              <thead>
                <tr>
                  <th>Categoría</th>
                  <th class="num">Créditos</th>
                  <th class="num">EAD</th>
                  <th class="num">PD promedio</th>
                  <th class="num">LGD promedio</th>
                  <th class="num">Pérdida esperada</th>
                  <th>Participación</th>
                </tr>
              </thead>
              <tbody>
                @for (f of d['categorias']; track f['categoria']) {
                  <tr>
                    <td><pjl-riesgo [categoria]="f['categoria']" /></td>
                    <td class="num">{{ f['creditos'] }}</td>
                    <td class="num">{{ f['ead'] | dinero }}</td>
                    <td class="num">{{ f['pdPromedio'] | pct: 1 : true }}</td>
                    <td class="num">{{ f['lgdPromedio'] | pct: 1 : true }}</td>
                    <td class="num principal">{{ f['perdidaEsperada'] | dinero }}</td>
                    <td class="barra-celda">
                      <span
                        class="barra"
                        [class]="'barra riesgo-' + f['categoria']"
                        [style.width.%]="participacion(f)"
                      ></span
                      ><span class="num muted">{{ participacion(f) | numero: 1 }} %</span>
                    </td>
                  </tr>
                } @empty {
                  <tr>
                    <td colspan="7">
                      <div class="vacio">
                        <strong>Sin provisiones para este período</strong
                        ><span>Se calculan en el próximo cierre diario.</span>
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
              @if (d['categorias'].length) {
                <tfoot>
                  <tr>
                    <th>Total</th>
                    <th class="num">{{ d['total']['creditos'] }}</th>
                    <th class="num">{{ d['total']['ead'] | dinero }}</th>
                    <th></th>
                    <th></th>
                    <th class="num">{{ d['total']['perdidaEsperada'] | dinero }}</th>
                    <th class="num">{{ cobertura() | pct: 2 }} de la EAD</th>
                  </tr>
                </tfoot>
              }
            </table>
          </div>
        </section>
      }

      <section class="panel" aria-labelledby="titulo-reportes">
        <h2 id="titulo-reportes">Reportes diarios</h2>
        <p class="suave intro">
          Gestión y pérdida esperada de cada cierre. Los genera el programador; el detalle se
          descarga en JSON.
        </p>
        <div class="tabla-marco">
          <table class="tabla">
            <thead>
              <tr>
                <th>Cierre</th>
                <th class="num">Créditos</th>
                <th class="num">Saldo en mora</th>
                <th class="num">Gestiones</th>
                <th class="num">Recaudado</th>
                <th class="num">Pérdida esperada</th>
                <th><span class="sr-only">Descargar</span></th>
              </tr>
            </thead>
            <tbody>
              @for (r of reportes(); track r['fecha']) {
                <tr>
                  <td>{{ r['fecha'] | fecha }}</td>
                  <td class="num">{{ r['creditos'] }}</td>
                  <td class="num">{{ r['saldoEnMora'] | dinero }}</td>
                  <td class="num">{{ r['gestiones'] }}</td>
                  <td class="num">{{ r['recaudado'] | dinero }}</td>
                  <td class="num principal">{{ r['perdidaEsperada'] | dinero }}</td>
                  <td>
                    <button
                      class="btn"
                      type="button"
                      (click)="descargar(r['fecha'])"
                      [attr.aria-label]="'Descargar el reporte del ' + r['fecha']"
                    >
                      Descargar
                    </button>
                  </td>
                </tr>
              } @empty {
                <tr>
                  <td colspan="7">
                    <div class="vacio">
                      <strong>Aún no hay reportes</strong
                      ><span>El primero se genera en el próximo cierre diario.</span>
                    </div>
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </section>

      @if (backtesting(); as b) {
        <section class="panel" aria-labelledby="titulo-backtesting">
          <h2 id="titulo-backtesting">Backtesting del Nanocrédito</h2>
          <p class="suave intro">{{ b['diagnostico']['mensaje'] }}</p>
          @if (b['total']['operaciones']) {
            <div class="tabla-marco">
              <table class="tabla">
                <thead>
                  <tr>
                    <th>Nivel</th>
                    <th class="num">Operaciones</th>
                    <th class="num">PD estimada</th>
                    <th class="num">Mora real</th>
                    <th class="num">Pérdida esperada</th>
                    <th class="num">Pérdida real</th>
                    <th class="num">Real / esperada</th>
                  </tr>
                </thead>
                <tbody>
                  @for (n of b['niveles']; track n['nivel']) {
                    <tr>
                      <td>{{ n['nivel'] | etiqueta }}</td>
                      <td class="num">{{ n['operaciones'] }}</td>
                      <td class="num">{{ n['pdEstimada'] | pct: 2 : true }}</td>
                      <td class="num">{{ n['moraReal'] | pct: 2 : true }}</td>
                      <td class="num">{{ n['perdidaEsperada'] | dinero }}</td>
                      <td class="num">{{ n['perdidaReal'] | dinero }}</td>
                      <td class="num principal">{{ n['razonAE'] | numero: 2 }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </section>
      }
    </div>
  `,
  styles: `
    .intro {
      max-width: 90ch;
    }
    tfoot th {
      font-size: var(--t-14);
      color: var(--tinta-900);
      text-transform: none;
      letter-spacing: 0;
      border-top: 1px solid var(--linea);
      border-bottom: 0;
      background: var(--superficie-2);
    }
    tfoot th.num {
      text-align: right;
    }
    .barra-celda {
      min-width: 200px;
      display: flex;
      align-items: center;
      gap: 10px;
    }
    .barra {
      display: block;
      height: 10px;
      border-radius: 0 var(--r-pill) var(--r-pill) 0;
      min-width: 2px;
      max-width: 140px;
    }
    .barra.riesgo-A {
      background: var(--riesgo-a);
    }
    .barra.riesgo-B {
      background: var(--riesgo-b);
    }
    .barra.riesgo-C {
      background: var(--ambar-600);
    }
    .barra.riesgo-D {
      background: var(--riesgo-d);
    }
    .barra.riesgo-E {
      background: var(--riesgo-e);
    }
  `,
})
export class Provisiones implements OnInit {
  private readonly api = inject(Api);
  protected readonly sesion = inject(Sesion);
  protected readonly datos = signal<Mapa | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly reportes = signal<Mapa[]>([]);
  protected readonly backtesting = signal<Mapa | null>(null);
  protected readonly cobertura = computed(() => {
    const t = this.datos()?.['total'];
    return t && t['ead'] ? (t['perdidaEsperada'] / t['ead']) * 100 : 0;
  });

  private pedido = 0;

  ngOnInit(): void {
    void this.cargar();
    void this.cargarReportes();
  }

  private async cargarReportes() {
    try {
      const [reportes, backtesting] = await Promise.all([
        this.api.get<Mapa[]>('/reportes/diarios'),
        this.api.get<Mapa>('/reportes/nanocredito/backtesting'),
      ]);
      this.reportes.set(reportes);
      this.backtesting.set(backtesting);
    } catch (e) {
      this.error.set(mensajeError(e));
    }
  }

  protected async descargar(fecha: string) {
    try {
      await this.api.descargar(`/reportes/diarios/${fecha}`, `reporte-${fecha}.json`);
    } catch (e) {
      this.error.set(mensajeError(e));
    }
  }

  protected async cargar(periodo?: string) {
    const n = ++this.pedido; // una respuesta que llega tarde no reemplaza a la del período actual
    try {
      const datos = await this.api.get<Mapa>('/provisiones', { periodo });
      if (n !== this.pedido) return;
      this.datos.set(datos);
      this.error.set(null);
    } catch (e) {
      if (n === this.pedido) this.error.set(mensajeError(e));
    }
  }

  protected participacion(f: Mapa): number {
    const t = this.datos()?.['total']?.['perdidaEsperada'];
    return t ? (f['perdidaEsperada'] / t) * 100 : 0;
  }
}

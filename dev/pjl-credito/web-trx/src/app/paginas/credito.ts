import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  linkedSignal,
  signal,
} from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, LEE_EXPEDIENTE, Sesion, errorAlAbrir, mensajeError } from '../nucleo/api';
import { Avisos, FORMATOS } from '../nucleo/formato';
import { Riesgo } from '../ui/etapas';
import { Icono } from '../ui/icono';
import { OpcionVista, Vistas } from '../ui/vistas';

type Mapa = Record<string, any>;

@Component({
  selector: 'pjl-credito',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Riesgo, Icono, Vistas, ...FORMATOS],
  template: `
    <div class="pagina">
      <a class="volver" [routerLink]="esVisita() ? '/visitas' : '/cartera'"
        ><pjl-icono nombre="arrow-left" [tam]="16" /> {{ esVisita() ? 'Visitas' : 'Cartera' }}</a
      >
      @if (error()) {
        <div class="aviso-error" role="alert">{{ error() }}</div>
      } @else if (c(); as c) {
        <header class="exp-cab">
          <div>
            <div class="linea-id">
              <span class="num op">{{ c['numeroOperacion'] }}</span>
              <span
                class="insignia"
                [class]="
                  'insignia ' +
                  (c['estado'] === 'VIGENTE'
                    ? 'ok'
                    : c['estado'] === 'CANCELADO'
                      ? 'neutro'
                      : 'peligro')
                "
                >{{ c['estado'] | etiqueta }}</span
              >
              <pjl-riesgo [categoria]="c['categoriaRiesgo']" />
            </div>
            <h1>{{ c['socio'] }}</h1>
            <p class="meta">
              <span>{{ c['producto'] }}</span><span
                >{{ c['monto'] | dinero }} a {{ c['plazoMeses'] }} meses ·
                {{ c['tasaNominal'] | pct: 2 }}</span
              >
              <span>Desembolso {{ c['fechaDesembolso'] | fecha }}</span>
              @if (veExpediente) {
                <a [routerLink]="['/solicitudes', c['idSolicitud']]">Ver expediente</a>
              }
            </p>
          </div>
          <dl class="saldos">
            <div>
              <dt>Saldo de capital</dt>
              <dd class="num">{{ c['saldoCapital'] | dinero }}</dd>
            </div>
            <div>
              <dt>Total adeudado hoy</dt>
              <dd class="num">{{ c['totalAdeudado'] | dinero }}</dd>
            </div>
            <div>
              <dt>Días de mora</dt>
              <dd class="num" [class.alto]="c['diasMora'] > 0">{{ c['diasMora'] }}</dd>
            </div>
            <div>
              <dt>Score de comportamiento</dt>
              <dd class="num">{{ c['scoreComportamiento'] ?? '—' }}</dd>
            </div>
          </dl>
        </header>

        <pjl-vistas [opciones]="vistas()" [(vista)]="vista" etiqueta="Elegir sección del crédito" />

        <div class="rejilla-2">
          <section class="panel" [class.fuera-de-vista]="vista() !== 'tabla'">
            <div class="panel-cab">
              <h2>Tabla de amortización</h2>
              <span class="muted">{{ c['cuotasPagadas'] }} de {{ c['plazoMeses'] }} pagadas</span>
            </div>
            <div class="tabla-marco alto">
              <table class="tabla">
                <thead>
                  <tr>
                    <th class="num">N.º</th>
                    <th>Vence</th>
                    <th class="num">Capital</th>
                    <th class="num">Interés</th>
                    <th class="num">Cuota</th>
                    <th class="num">Mora</th>
                    <th class="num">Saldo</th>
                    <th>Estado</th>
                  </tr>
                </thead>
                <tbody>
                  @for (q of c['tabla']; track q['idCuota']) {
                    <tr [class.vencida]="q['estado'] === 'VENCIDA'">
                      <td class="num">{{ q['numero'] }}</td>
                      <td>{{ q['fechaVencimiento'] | fecha }}</td>
                      <td class="num">{{ q['capital'] | dinero }}</td>
                      <td class="num">{{ q['interes'] | dinero }}</td>
                      <td class="num principal">{{ q['valorCuota'] | dinero }}</td>
                      <td class="num">{{ q['moraPendiente'] | dinero }}</td>
                      <td class="num">{{ q['saldoCapital'] | dinero }}</td>
                      <td>
                        <span
                          class="insignia"
                          [class]="
                            'insignia ' +
                            (q['estado'] === 'PAGADA'
                              ? 'ok'
                              : q['estado'] === 'VENCIDA'
                                ? 'peligro'
                                : q['estado'] === 'PARCIAL'
                                  ? 'aviso'
                                  : 'neutro')
                          "
                          >{{ q['estado'] | etiqueta }}
                          @if (q['diasAtraso'] > 0) {
                            · {{ q['diasAtraso'] }} d
                          }
                        </span>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          </section>

          <div class="lateral">
            @if (puedePagar()) {
              <section class="panel" [class.fuera-de-vista]="vista() !== 'pago'">
                <div class="panel-cab">
                  <h2>{{ propone() ? 'Recaudo de cobranza' : 'Pago en ventanilla' }}</h2>
                </div>
                <form class="panel-cuerpo pila" (ngSubmit)="cobrar()">
                  <div class="campo">
                    <label for="monto-pago">Monto recibido</label>
                    <div class="entrada-prefijo">
                      <span>$</span
                      ><input
                        id="monto-pago"
                        class="entrada num"
                        type="number"
                        min="0.01"
                        step="0.01"
                        name="monto"
                        [readonly]="datosFijos()"
                        [(ngModel)]="montoPago"
                      />
                    </div>
                    <span class="ayuda">{{
                      propone()
                        ? 'El crédito no cambia hasta que Operaciones confirme el recaudo.'
                        : 'Se aplica a mora, interés y capital desde la cuota más antigua.'
                    }}</span>
                  </div>
                  <div class="campo">
                    <label for="comprobante">Número del comprobante</label>
                    <input
                      id="comprobante"
                      class="entrada"
                      name="comprobante"
                      maxlength="40"
                      autocomplete="off"
                      [readonly]="datosFijos()"
                      [(ngModel)]="comprobante"
                    />
                  </div>
                  @if (dudoso()) {
                    <p class="falta" role="status">
                      No sabemos si el pago quedó registrado. Reintenta con los mismos datos o
                      recarga la página para comprobarlo.
                    </p>
                  }
                  <button class="btn btn-primario" type="submit" [disabled]="!!trabajando()">
                    @if (trabajando() === 'pago') {
                      <span class="giro"></span>
                    }
                    {{ propone() ? 'Proponer recaudo' : 'Registrar pago' }}
                  </button>
                </form>
              </section>
            }
            @if (puedeGestionar()) {
              <section class="panel" [class.fuera-de-vista]="vista() !== 'cobranza'">
                <div class="panel-cab">
                  <h2>Gestión de cobranza</h2>
                  <span class="insignia aviso">{{ c['faseCobranza'] | etiqueta }}</span>
                </div>
                @if (!pendiente()) {
                  @if (sesion.actua('CARTERA')) {
                    <form class="panel-cuerpo pila" (ngSubmit)="asignar()">
                      <p class="muted">
                        Asigna el caso a un gestor de cobranza (CU-6.2). Lo ejecutará desde su
                        bandeja.
                      </p>
                      <div class="campo">
                        <label for="gst">Gestor</label>
                        <select
                          id="gst"
                          class="entrada"
                          name="gst"
                          [(ngModel)]="asignacion.idGestor"
                        >
                          @for (g of gestores(); track g['idUsuario']) {
                            <option [ngValue]="g['idUsuario']">{{ g['nombreCompleto'] }}</option>
                          }
                        </select>
                      </div>
                      <div class="campo">
                        <label for="fas">Fase</label>
                        <select id="fas" class="entrada" name="fas" [(ngModel)]="asignacion.fase">
                          <option value="PREVENTIVA">Preventiva</option>
                          <option value="TEMPRANA">Temprana</option>
                          <option value="JUDICIAL">Judicial</option>
                        </select>
                      </div>
                      <div class="campo">
                        <label for="oba">Indicaciones</label
                        ><textarea
                          id="oba"
                          class="entrada"
                          name="oba"
                          rows="2"
                          [(ngModel)]="asignacion.observacion"
                        ></textarea>
                      </div>
                      <button class="btn" type="submit" [disabled]="!!trabajando()">
                        @if (trabajando() === 'asignar') {
                          <span class="giro"></span>
                        }
                        Asignar a cobranza
                      </button>
                    </form>
                  } @else {
                    <p class="panel-cuerpo muted">
                      Sin casos asignados. El analista de cartera asigna la gestión.
                    </p>
                  }
                } @else {
                  <form class="panel-cuerpo pila" (ngSubmit)="gestionar()">
                    <p class="muted">
                      Asignada a {{ pendiente()!['gestor'] }} ·
                      {{ pendiente()!['fechaAsignacion'] | fecha: true }}
                      @if (pendiente()!['observacion']) {
                        · {{ pendiente()!['observacion'] }}
                      }
                    </p>
                    <div class="campo">
                      <label for="acc">Acción</label>
                      <select id="acc" class="entrada" name="acc" [(ngModel)]="gestion.accion">
                        <option value="LLAMADA">Llamada</option>
                        <option value="MENSAJE">Mensaje</option>
                        <option value="VISITA">Visita</option>
                        <option value="NOTIFICACION">Notificación</option>
                        <option value="ACUERDO_PAGO">Acuerdo de pago</option>
                        <option value="DEMANDA">Demanda judicial</option>
                      </select>
                    </div>
                    <div class="campo">
                      <label for="res">Resultado</label>
                      <select id="res" class="entrada" name="res" [(ngModel)]="gestion.resultado">
                        <option value="CONTACTADO">Contactado</option>
                        <option value="NO_CONTACTADO">No contactado</option>
                        <option value="PROMESA_PAGO">Promesa de pago</option>
                        <option value="PAGO_REALIZADO">Pago realizado</option>
                        <option value="RENUENTE">Renuente</option>
                      </select>
                    </div>
                    @if (hayCompromiso()) {
                      <div class="campo">
                        <label for="fc">Fecha del compromiso</label
                        ><input
                          id="fc"
                          class="entrada"
                          type="date"
                          name="fc"
                          [(ngModel)]="gestion.fechaCompromiso"
                        />
                        @if (gestion.accion === 'ACUERDO_PAGO') {
                          <span class="ayuda">Debe ser posterior a hoy.</span>
                        }
                      </div>
                      <div class="campo">
                        <label for="mc">Monto del compromiso</label>
                        <div class="entrada-prefijo">
                          <span>$</span
                          ><input
                            id="mc"
                            class="entrada num"
                            type="number"
                            min="0.01"
                            step="0.01"
                            name="mc"
                            [(ngModel)]="gestion.montoCompromiso"
                          />
                        </div>
                      </div>
                    }
                    <div class="campo">
                      <label for="ob">Observación</label
                      ><textarea
                        id="ob"
                        class="entrada"
                        name="ob"
                        rows="2"
                        [(ngModel)]="gestion.observacion"
                      ></textarea>
                    </div>
                    <button class="btn" type="submit" [disabled]="!!trabajando()">
                      @if (trabajando() === 'gestion') {
                        <span class="giro"></span>
                      }
                      Registrar gestión
                    </button>
                  </form>
                }
              </section>
            }
            @if (errorAccion()) {
              <p class="aviso-error" role="alert">{{ errorAccion() }}</p>
            }
            <section class="panel" [class.fuera-de-vista]="vista() !== 'historial'">
              <div class="panel-cab"><h2>Historial</h2></div>
              <ul class="historial">
                @for (g of c['gestiones']; track g['idGestion']) {
                  <li>
                    <strong>{{
                      g['estado'] === 'ASIGNADA'
                        ? 'Asignada a cobranza · ' + (g['fase'] | etiqueta)
                        : (g['accion'] | etiqueta) + ' · ' + (g['resultado'] | etiqueta)
                    }}</strong><span>{{ g['observacion'] }}</span
                    ><span class="muted">{{ g['gestor'] }} · {{ g['fecha'] | fecha: true }}</span>
                  </li>
                }
                @for (p of c['pagos'].slice(0, 6); track p['idPago']) {
                  <li>
                    <strong>Pago {{ p['monto'] | dinero }} · {{ p['canal'] | etiqueta }}</strong
                    ><span class="muted"
                      >{{ p['referencia'] }} · {{ p['fechaPago'] | fecha: true }}</span
                    >
                  </li>
                }
                @if (!c['gestiones'].length && !c['pagos'].length) {
                  <li class="muted">Sin movimientos todavía.</li>
                }
              </ul>
            </section>
          </div>
        </div>
      } @else {
        <div class="esqueleto" [style.height.px]="120" [style.border-radius.px]="16"></div>
        <div class="esqueleto" [style.height.px]="420" [style.border-radius.px]="16"></div>
      }
    </div>
  `,
  styles: `
    .volver {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      font-weight: 700;
      font-size: var(--t-13);
      text-decoration: none;
      align-self: flex-start;
      min-height: 32px;
    }
    .exp-cab {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-end;
      gap: 20px;
    }
    .linea-id {
      display: flex;
      align-items: center;
      gap: 10px;
      margin-bottom: 8px;
    }
    .op {
      font-weight: 800;
      color: var(--azul-700);
    }
    .meta {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 16px;
      margin-top: 8px;
      color: var(--tinta-600);
      font-size: var(--t-13);
    }
    .saldos {
      display: grid;
      grid-template-columns: repeat(4, auto);
      gap: 4px 28px;
      margin: 0;
    }
    .saldos dt {
      font-size: var(--t-12);
      color: var(--tinta-500);
      font-weight: 600;
    }
    .saldos dd {
      margin: 0;
      font-size: var(--t-20);
      font-weight: 800;
      color: var(--azul-900);
    }
    .saldos dd.alto {
      color: var(--peligro-700);
    }
    @media (max-width: 700px) {
      .saldos {
        grid-template-columns: repeat(2, auto);
      }
    }
    .alto {
      max-height: 560px;
      overflow: auto;
    }
    tr.vencida td {
      background: var(--peligro-100);
    }
    .lateral {
      display: flex;
      flex-direction: column;
      gap: 20px;
    }
    .pila {
      display: flex;
      flex-direction: column;
      gap: 14px;
    }
    .historial {
      list-style: none;
      margin: 0;
      padding: 0 20px 16px;
      display: flex;
      flex-direction: column;
      gap: 12px;
    }
    .historial li {
      display: flex;
      flex-direction: column;
      gap: 2px;
      font-size: var(--t-13);
      padding-bottom: 12px;
      border-bottom: 1px solid var(--tinta-100);
    }
    .historial li:last-child {
      border-bottom: 0;
    }
  `,
})
export class Credito {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  protected readonly sesion = inject(Sesion);
  protected readonly veExpediente = this.sesion.puede(...LEE_EXPEDIENTE);
  readonly id = input.required<string>();
  /** `?desde=visitas`: el gestor viene a registrar una visita y vuelve a esa lista. */
  readonly desde = input<string>();
  protected readonly esVisita = computed(() => this.desde() === 'visitas');
  protected readonly c = signal<Mapa | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly errorAccion = signal<string | null>(null);
  protected readonly trabajando = signal<string | null>(null);
  /** El gestor propone lo que recibe de su caso; Operaciones registra pagos y confirma lo propuesto. */
  protected readonly propone = computed(() => this.sesion.es('COBRANZA') && !!this.pendiente());
  protected readonly puedePagar = computed(
    () => this.c()?.['estado'] !== 'CANCELADO' && (this.sesion.es('OPERACIONES') || this.propone()),
  );
  protected readonly puedeGestionar = computed(
    () => this.c()?.['estado'] !== 'CANCELADO' && this.sesion.actua('COBRANZA', 'CARTERA'),
  );
  /** Pantallas pequeñas: una sección a la vez; Pago y Cobranza solo si el rol puede usarlas. */
  protected readonly vistas = computed<OpcionVista[]>(() => [
    { id: 'tabla', texto: 'Amortización' },
    ...(this.puedePagar() ? [{ id: 'pago', texto: this.propone() ? 'Recaudo' : 'Pago' }] : []),
    ...(this.puedeGestionar() ? [{ id: 'cobranza', texto: 'Cobranza' }] : []),
    { id: 'historial', texto: 'Historial' },
  ]);
  protected readonly vista = linkedSignal<string>(() => (this.esVisita() ? 'cobranza' : 'tabla'));
  protected montoPago: number | null = null;
  protected comprobante = '';
  /** Identifica el pago: se conserva mientras no haya respuesta, para que un reintento no lo registre dos veces. */
  private clavePago = '';
  /** El último envío quedó sin respuesta: la clave solo sirve para repetirlo tal cual. */
  protected readonly dudoso = signal(false);
  protected readonly datosFijos = computed(() => this.dudoso() || this.trabajando() === 'pago');
  protected readonly pendiente = computed<Mapa | null>(
    () => (this.c()?.['gestiones'] ?? []).find((g: Mapa) => g['estado'] === 'ASIGNADA') ?? null,
  );
  protected readonly gestores = signal<Mapa[]>([]);
  protected asignacion = { idGestor: null as number | null, fase: 'PREVENTIVA', observacion: '' };
  protected gestion = this.gestionVacia();

  constructor() {
    effect(() => {
      this.gestion = this.gestionVacia(); // otro crédito, otra cuota propuesta
      this.otroPago();
      void this.cargar(this.id());
    });
  }

  private gestionVacia() {
    return {
      accion: this.esVisita() ? 'VISITA' : 'LLAMADA',
      resultado: 'CONTACTADO',
      fechaCompromiso: '',
      montoCompromiso: null as number | null,
      observacion: '',
    };
  }

  /** La API exige fecha en una promesa, y fecha futura y monto en un acuerdo, sea cual sea el resultado. */
  protected hayCompromiso() {
    return this.gestion.resultado === 'PROMESA_PAGO' || this.gestion.accion === 'ACUERDO_PAGO';
  }

  private async cargar(id = this.id()) {
    try {
      const c = await this.api.get<Mapa>(`/cartera/${id}`);
      this.c.set(c);
      // Se sugiere todo lo vencido (`pendiente` incluye la mora); al día, la próxima cuota. Con mora ya venció, aunque el
      // proceso diario todavía no la haya marcado
      const porPagar = (c['tabla'] as Mapa[]).filter((q) => q['estado'] !== 'PAGADA');
      const vencidas = porPagar.filter((q) => q['estado'] === 'VENCIDA' || q['moraPendiente'] > 0);
      const cuotas = vencidas.length ? vencidas : porPagar.slice(0, 1);
      this.montoPago = cuotas.length
        ? Math.round(cuotas.reduce((t, q) => t + Number(q['pendiente']), 0) * 100) / 100
        : null;
      this.asignacion.fase = c['faseCobranza'] ?? 'PREVENTIVA';
      this.gestion.montoCompromiso ??= c['cuotaMensual'] ?? null; // propone la cuota; el gestor la ajusta
      if (this.sesion.actua('CARTERA') && !this.gestores().length) {
        const g = await this.api.get<Mapa[]>('/cobranzas/gestores');
        this.gestores.set(g);
        this.asignacion.idGestor = g[0]?.['idUsuario'] ?? null;
      }
    } catch (e) {
      this.error.set(errorAlAbrir(e, 'El crédito'));
    }
  }

  private async hacer(nombre: string, fn: () => Promise<unknown>, ok: string) {
    this.trabajando.set(nombre);
    this.errorAccion.set(null);
    try {
      await fn();
      await this.cargar();
      this.avisos.mostrar(ok);
    } catch (e) {
      this.errorAccion.set(mensajeError(e));
    } finally {
      this.trabajando.set(null);
    }
  }

  private otroPago() {
    this.comprobante = '';
    this.clavePago = '';
    this.dudoso.set(false);
  }

  protected async cobrar(): Promise<void> {
    if (this.trabajando()) return;
    const comprobante = this.comprobante.trim();
    if (!comprobante) {
      this.errorAccion.set('Escribe el número del comprobante entregado al socio.');
      return;
    }
    const datos = { monto: this.montoPago, comprobante };
    const propone = this.propone();
    this.clavePago ||= crypto.randomUUID();
    await this.hacer(
      'pago',
      async () => {
        if (propone) await this.api.post(`/cartera/${this.id()}/recaudos`, datos);
        else await this.pagar(datos);
        this.otroPago();
      },
      propone
        ? 'Recaudo propuesto. Operaciones lo confirma antes de aplicarlo al crédito.'
        : 'Pago registrado y aplicado a la tabla de amortización.',
    );
  }
  private async pagar(datos: { monto: number | null; comprobante: string }) {
    try {
      await this.api.post(`/cartera/${this.id()}/pagos`, { ...datos, clave: this.clavePago });
    } catch (e) {
      const estado = e instanceof HttpErrorResponse ? e.status : 0;
      if (estado === 0 || estado >= 500) this.dudoso.set(true);
      else if (estado !== 429) {
        // Rechazado: no se registró, y lo que se corrija es otro pago
        this.clavePago = '';
        this.dudoso.set(false);
      }
      throw e;
    }
  }

  protected gestionar() {
    return this.hacer(
      'gestion',
      async () => {
        const compromiso = this.hayCompromiso();
        await this.api.put(`/cobranzas/${this.pendiente()!['idGestion']}`, {
          ...this.gestion,
          fechaCompromiso: (compromiso && this.gestion.fechaCompromiso) || null,
          montoCompromiso: compromiso ? this.gestion.montoCompromiso : null,
        });
        this.gestion = this.gestionVacia();
      },
      'Gestión de cobranza registrada.',
    );
  }
  /** SD-06 · CU-6.2: el analista de cartera asigna el caso a un gestor. */
  protected asignar() {
    const alerta = (this.c()?.['alertas'] ?? []).find((a: Mapa) => !a['atendida']);
    return this.hacer(
      'asignar',
      () =>
        this.api.post('/cobranzas', {
          idCredito: this.id(),
          idAlerta: alerta?.['idAlerta'] ?? null,
          ...this.asignacion,
          observacion: this.asignacion.observacion || null,
        }),
      'Caso asignado al gestor de cobranza.',
    );
  }
}

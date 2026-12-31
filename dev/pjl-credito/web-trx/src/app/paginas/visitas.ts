import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api, Sesion, mensajeError } from '../nucleo/api';
import { FORMATOS } from '../nucleo/formato';
import { Icono } from '../ui/icono';
import { Paginador, paginar, subirLista } from '../ui/paginador';

type Mapa = Record<string, any>;

/** «zamora» encuentra «Zamorá»: la búsqueda no distingue tildes ni mayúsculas. */
const plano = (t: string) => t.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();

/** «10 de Agosto y Azuay, 7-22». */
function calle(v: Mapa): string {
  const esquina = [v['callePrincipal'], v['calleTransversal']].filter(Boolean).join(' y ');
  return [esquina, v['numeroCasa']].filter(Boolean).join(', ');
}

/** «Centro, El Sagrario, Loja»: si la parroquia, el cantón y la provincia se llaman igual, sale una vez. */
function sector(v: Mapa): string {
  const partes = [v['barrio'], v['parroquia'], v['canton'], v['provincia']];
  return [...new Set(partes.filter(Boolean))].join(', ');
}

/**
 * CU-6.2 · Visitas en domicilio: los créditos de LST_MORA_4M (más de 90 días de mora) con la dirección del deudor.
 * La regla de mora y el alcance los aplica core-api: el gestor recibe solo sus casos asignados.
 */
@Component({
  selector: 'pjl-visitas',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, Icono, Paginador, ...FORMATOS],
  template: `
    <div class="pagina fija">
      <header class="cabecera">
        <div>
          <h1>Visitas de cobranza</h1>
        </div>
        <p class="suave">
          {{
            esGestor
              ? 'Tus casos asignados con más de 90 días de mora.'
              : 'Créditos con más de 90 días de mora, para notificar en domicilio.'
          }}
          La visita se registra en el crédito.
        </p>
      </header>

      <section class="panel lista">
        <div class="filtros">
          <label class="busqueda">
            <span class="sr-only">Buscar por socio, operación o dirección</span>
            <pjl-icono nombre="buscar" [tam]="17" />
            <input
              class="entrada"
              type="search"
              placeholder="Buscar por socio, operación o dirección"
              [ngModel]="q() ?? ''"
              (ngModelChange)="buscar($event)"
              name="q"
            />
          </label>
        </div>
        <div class="desplazable" id="lista-visitas" tabindex="-1">
          @if (error()) {
            <div class="panel-cuerpo pila">
              <div class="aviso-error" role="alert">{{ error() }}</div>
              <div>
                <button type="button" class="btn" (click)="cargar()">
                  <pjl-icono nombre="refrescar" [tam]="16" /> Reintentar
                </button>
              </div>
            </div>
          } @else if (filas()) {
            <div class="tabla-marco">
              <table class="tabla">
                <thead>
                  <tr>
                    <th>Socio</th>
                    <th>Domicilio</th>
                    <th>Operación</th>
                    <th class="num">Vencido</th>
                    <th class="num">Mora</th>
                    <th>Última gestión</th>
                  </tr>
                </thead>
                <tbody>
                  @for (v of visibles(); track v['idCredito']) {
                    <tr
                      class="fila-link"
                      tabindex="0"
                      (click)="abrir(v)"
                      (keydown.enter)="abrir(v)"
                      [attr.aria-label]="'Abrir ' + v['numeroOperacion'] + ' de ' + v['socio']"
                    >
                      <td class="k-socio">
                        <span class="principal">{{ v['socio'] }}</span>
                        <span class="secundario num">{{ v['cedula'] }}</span>
                        @if (v['celular']) {
                          <a
                            class="celular num"
                            [href]="'tel:' + v['celular']"
                            [attr.aria-label]="'Llamar a ' + v['socio'] + ' al ' + v['celular']"
                            (click)="$event.stopPropagation()"
                            (keydown.enter)="$event.stopPropagation()"
                            ><pjl-icono nombre="telefono" [tam]="14" />{{ v['celular'] }}</a
                          >
                        }
                      </td>
                      <td class="k-dom">
                        @if (v['calle'] || v['sector']) {
                          <span class="principal">{{
                            v['calle'] || 'Calle sin registrar'
                          }}</span><span class="secundario">{{ v['sector'] }}</span>
                          @if (v['referenciaUbicacion']) {
                            <span class="secundario">Ref.: {{ v['referenciaUbicacion'] }}</span>
                          }
                        } @else {
                          <span class="suave">Sin domicilio registrado</span>
                        }
                      </td>
                      <td class="k-op">
                        <span class="num">{{ v['numeroOperacion'] }}</span><span
                          class="secundario"
                          >{{ v['producto'] }}</span
                        >
                      </td>
                      <td class="num k-vencido">
                        <span class="principal">{{ v['montoVencido'] | dinero }}</span><span
                          class="secundario"
                          >{{ v['cuotasVencidas'] }}
                          {{ v['cuotasVencidas'] === 1 ? 'cuota' : 'cuotas' }}</span
                        >
                      </td>
                      <td class="num k-mora">
                        <span class="mora">{{ v['diasMora'] }} d</span>
                      </td>
                      <td class="k-gestion">
                        @if (v['ultimaGestion']) {
                          {{ v['ultimaGestion'] | fecha }}
                        } @else {
                          <span class="suave">Sin gestiones</span>
                        }
                      </td>
                    </tr>
                  } @empty {
                    <tr class="sin-filas">
                      <td colspan="6">
                        <div class="vacio">
                          @if (filas()!.length) {
                            <strong>Ninguna visita coincide con la búsqueda</strong>
                          } @else if (esGestor) {
                            <strong>No tienes visitas asignadas</strong>
                            <span>Cartera asigna los casos desde cada crédito.</span>
                          } @else {
                            <strong>No hay créditos con más de 90 días de mora</strong>
                          }
                        </div>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <div class="panel-cuerpo carga" role="status" aria-label="Cargando las visitas">
              @for (i of [1, 2, 3, 4, 5, 6]; track i) {
                <div class="esqueleto" style="height: 60px"></div>
              }
            </div>
          }
        </div>
        @if (!error()) {
          <pjl-paginador
            [total]="encontradas().length"
            [pagina]="paginaNum()"
            (cambiar)="irA($event)"
            etiqueta="Páginas de las visitas"
          />
        }
      </section>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .lista {
      container-type: inline-size;
    }
    .filtros {
      padding: 16px var(--relleno-panel);
      border-bottom: 1px solid var(--linea);
    }
    .busqueda {
      display: block;
      position: relative;
      max-width: 460px;
    }
    .busqueda pjl-icono {
      position: absolute;
      left: 12px;
      top: 50%;
      transform: translateY(-50%);
      color: var(--tinta-500);
    }
    .busqueda .entrada {
      padding-left: 38px;
    }
    .carga {
      display: grid;
      gap: 10px;
      padding-top: 16px;
    }
    .celular {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      margin-top: 4px;
      font-size: var(--t-13);
      font-weight: 600;
    }
    .mora {
      font-weight: 800;
      color: var(--peligro-700);
    }
    .k-dom {
      min-width: 220px;
    }
    .k-op,
    .k-vencido,
    .k-mora,
    .k-gestion {
      white-space: nowrap;
    }
    /* Tarjetas cuando la lista mide menos de 860 px: el gestor la consulta en el teléfono, camino a la visita */
    @container (max-width: 860px) {
      thead {
        display: none;
      }
      .tabla,
      tbody,
      tr,
      td {
        display: block;
      }
      tr.fila-link {
        display: grid;
        grid-template-columns: minmax(0, 1fr) auto;
        grid-template-areas: 'socio mora' 'dom dom' 'op vencido' 'gestion gestion';
        gap: 10px 12px;
        padding: 14px var(--relleno-panel);
        border-bottom: 1px solid var(--tinta-100);
      }
      .panel .tabla tr.fila-link > td {
        padding: 0;
        border: 0;
      }
      .k-socio {
        grid-area: socio;
      }
      .k-dom {
        grid-area: dom;
        min-width: 0;
      }
      .k-op {
        grid-area: op;
        white-space: normal;
      }
      .k-vencido {
        grid-area: vencido;
      }
      .k-mora {
        grid-area: mora;
      }
      .k-gestion {
        grid-area: gestion;
        font-size: var(--t-13);
      }
      .k-gestion::before {
        content: 'Última gestión: ';
        color: var(--tinta-500);
      }
      .celular {
        min-height: 44px;
        margin-top: 0;
      }
    }
  `,
})
export class Visitas {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly esGestor = inject(Sesion).es('COBRANZA');
  readonly q = input<string>();
  readonly pagina = input<string>();

  protected readonly filas = signal<Mapa[] | null>(null);
  protected readonly error = signal<string | null>(null);
  /** La API devuelve la lista completa: se busca aquí, sin volver a pedirla. */
  protected readonly encontradas = computed(() => {
    const palabras = plano(this.q() ?? '').split(/\s+/);
    return (this.filas() ?? []).filter((v) => palabras.every((p) => v['texto'].includes(p)));
  });
  private readonly pagina6 = computed(() => paginar(this.encontradas(), this.pagina()));
  protected readonly paginaNum = computed(() => this.pagina6().actual);
  protected readonly visibles = computed(() => this.pagina6().visibles);
  private temporizador?: ReturnType<typeof setTimeout>;

  constructor() {
    void this.cargar();
  }

  protected async cargar() {
    this.error.set(null);
    this.filas.set(null);
    try {
      const visitas = await this.api.get<Mapa[]>('/cobranzas/visitas');
      this.filas.set(
        visitas.map((v) => {
          const domicilio = { calle: calle(v), sector: sector(v) };
          const texto = [v['socio'], v['numeroOperacion'], domicilio.calle, domicilio.sector];
          return { ...v, ...domicilio, texto: plano(texto.join(' ')) };
        }),
      );
    } catch (e) {
      this.error.set(mensajeError(e));
    }
  }

  protected buscar(t: string) {
    clearTimeout(this.temporizador);
    this.temporizador = setTimeout(() => this.ir({ q: t.trim() || null, pagina: null }), 250);
  }
  protected irA(p: number) {
    this.ir({ pagina: p <= 1 ? null : p });
    subirLista('lista-visitas');
  }
  private ir(queryParams: Record<string, string | number | null>) {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge', replaceUrl: true });
  }
  protected abrir(v: Mapa) {
    void this.router.navigate(['/cartera', v['idCredito']], { queryParams: { desde: 'visitas' } });
  }
}

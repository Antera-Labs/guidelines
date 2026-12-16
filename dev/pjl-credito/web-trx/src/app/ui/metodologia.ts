import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { FORMATOS } from '../nucleo/formato';

const CINCO_C = [
  { clave: 'caracter', texto: 'Carácter' },
  { clave: 'capacidad', texto: 'Capacidad' },
  { clave: 'capital', texto: 'Capital' },
  { clave: 'colateral', texto: 'Colateral' },
  { clave: 'condiciones', texto: 'Condiciones' },
];

/**
 * Detalle de la evaluación (tb_evaluacion.detalle): metodología KISS GLM v15 (5 C's, PD interna, del buró y
 * maestra, pricing RAROC y veredicto maestro) o nanocrédito digital v2 (puntaje, nivel y cupo), con la
 * explicación del dictamen y las políticas que la respaldan (RAG).
 */
@Component({
  selector: 'pjl-metodologia',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [...FORMATOS],
  templateUrl: './metodologia.html',
  styleUrl: './metodologia.css',
})
export class Metodologia {
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  readonly detalle = input.required<Record<string, any>>();
  /** Nanocrédito sin historial en el buró: no hay PD ni TNA óptima que mostrar (ADR 0008). */
  protected readonly sinPd = computed(
    () => this.detalle()['riesgo']?.['fuentePdInterna'] === 'NO_DETERMINADA',
  );
  protected readonly cincoC = CINCO_C;
}

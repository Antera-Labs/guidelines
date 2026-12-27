/**
 * Pago enviado del que aún no se conoce el resultado. Se guarda antes de enviarlo y se repite con la misma clave y el
 * mismo monto, aunque el socio salga de la pantalla o la recargue: así core-api lo reconoce y no lo cobra otra vez.
 */
export interface PagoPendiente {
  clave: string;
  monto: number;
}
const llave = (idCredito: number) => `pjl.movil.pago.${idCredito}`;

export function leerPendiente(idCredito: number): PagoPendiente | null {
  try {
    return JSON.parse(sessionStorage.getItem(llave(idCredito)) ?? 'null') as PagoPendiente | null;
  } catch {
    return null;
  }
}

export function guardarPendiente(idCredito: number, pago: PagoPendiente): void {
  sessionStorage.setItem(llave(idCredito), JSON.stringify(pago));
}

export function olvidarPendiente(idCredito: number): void {
  sessionStorage.removeItem(llave(idCredito));
}

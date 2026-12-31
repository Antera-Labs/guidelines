import { DestroyRef, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { Sesion } from './api';

/**
 * Texto buscado en una lista. Puede ser el nombre, la cédula o la dirección de un socio, así que vive solo en memoria:
 * en la URL quedaría en el historial del navegador y en el registro de acceso del servidor (LOPDP Art. 10).
 * Se conserva al volver con «Atrás»; al entrar por el menú, la lista empieza sin filtro.
 */
export function busqueda(alCambiar: () => void) {
  const { busquedas } = inject(Sesion);
  const lista = inject(ActivatedRoute).snapshot.routeConfig?.path ?? '';
  if (inject(Router).currentNavigation()?.trigger !== 'popstate') busquedas.delete(lista);
  const texto = signal(busquedas.get(lista) ?? '');
  let temporizador: ReturnType<typeof setTimeout> | undefined;
  inject(DestroyRef).onDestroy(() => clearTimeout(temporizador));

  return {
    texto: texto.asReadonly(),
    buscar(escrito: string): void {
      clearTimeout(temporizador);
      temporizador = setTimeout(() => {
        busquedas.set(lista, escrito.trim());
        texto.set(escrito.trim());
        alCambiar();
      }, 250);
    },
  };
}

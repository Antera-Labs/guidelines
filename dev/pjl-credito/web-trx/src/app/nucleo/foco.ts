import { ElementRef, Injector, afterNextRender, inject } from '@angular/core';

/** Devuelve una función que lleva el foco a un elemento del componente, después de dibujarlo. */
export function enfocador(): (selector: string) => void {
  const injector = inject(Injector);
  const raiz = inject<ElementRef<HTMLElement>>(ElementRef);
  return (selector) =>
    afterNextRender(() => raiz.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector,
    });
}

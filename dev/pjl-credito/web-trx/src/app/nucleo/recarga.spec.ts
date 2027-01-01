import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Pantalla } from '../../pruebas/soporte';
import { Recarga } from './recarga';

const PANEL = { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] };
const FALTA = new TypeError('Failed to fetch dynamically imported module: /chunk-VIEJO.js');

@Component({ template: 'pantalla nueva' })
class Nueva {}

/** Abre el panel y deja una ruta cuyo fragmento de código responde lo que la prueba decida. */
async function preparar() {
  const p = await Pantalla.abrir('/panel', 'ASESOR', { 'GET /panel': PANEL });
  const cargar = vi.fn((): Promise<typeof Nueva> => Promise.reject(FALTA));
  const router = TestBed.inject(Router);
  router.resetConfig([{ path: 'otra', loadComponent: cargar }, ...router.config]);
  const abrir = vi.spyOn(TestBed.inject(Recarga), 'abrir').mockImplementation(() => undefined);
  const ir = async (ruta: string) => {
    await p.ir(ruta).catch(() => undefined);
    await p.reposo();
  };
  return { p, cargar, abrir, ir };
}

beforeEach(() => sessionStorage.clear());

describe('fragmento de código que ya no está tras un despliegue', () => {
  it('recarga una sola vez en la ruta pedida; si sigue faltando, lo explica', async () => {
    const { p, abrir, ir } = await preparar();
    await ir('/otra?a=1');
    expect(abrir).toHaveBeenCalledExactlyOnceWith('/otra?a=1');

    await ir('/otra?a=1'); // tras la recarga tampoco está
    expect(abrir).toHaveBeenCalledTimes(1);
    expect(p.uno('[role=alert]').textContent).toContain('No pudimos abrir esta pantalla');

    await p.pulsar('Volver a cargar'); // lo decide la persona
    expect(abrir).toHaveBeenCalledTimes(2);
  });

  it('cuando una pantalla abre bien, el aviso se quita y otro despliegue puede recargar de nuevo', async () => {
    const { p, cargar, abrir, ir } = await preparar();
    await ir('/otra');
    await ir('/otra');
    cargar.mockResolvedValue(Nueva);
    await ir('/otra');
    expect(p.texto).toContain('pantalla nueva');
    expect(p.raiz.querySelector('[role=alert]')).toBeNull();
    expect(sessionStorage.getItem('pjl.web.recarga')).toBeNull();
    expect(abrir).toHaveBeenCalledTimes(1);
  });

  it('sin red no recarga: la página se perdería', async () => {
    const { p, abrir, ir } = await preparar();
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
    await ir('/otra');
    expect(abrir).not.toHaveBeenCalled();
    expect(p.texto).toContain('No pudimos abrir esta pantalla');
    vi.restoreAllMocks();
  });

  it('otro error al abrir una pantalla no recarga', async () => {
    const { cargar, abrir, ir } = await preparar();
    cargar.mockRejectedValue(new Error('otro'));
    await ir('/otra');
    expect(abrir).not.toHaveBeenCalled();
  });
});

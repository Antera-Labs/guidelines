import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Pantalla, fallo } from '../../pruebas/soporte';
import { TEXTO } from '../../pruebas/textos';

const PREFIJO = 'pjl.web.borradores.';
const guardados = () => Object.keys(sessionStorage).filter((k) => k.startsWith(PREFIJO));
const PANEL = { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] };
const RED = {
  'GET /panel': PANEL,
  'GET /auth/demo': fallo(404),
  'POST /auth/salir': null,
  'GET /catalogos/productos': [],
  'GET /textos/AUTORIZACION': TEXTO,
};
const SALIDAS = 'pjl.web.sesion';
/** Lo que avisa otra pestaña del navegador cuando una persona cierra allí su sesión. */
function salirEnOtraPestana(usuario: string): void {
  const otra = new BroadcastChannel(SALIDAS);
  otra.postMessage(usuario);
  setTimeout(() => otra.close(), 200);
}

async function escribiendo(mas: Record<string, unknown> = {}): Promise<Pantalla> {
  const p = await Pantalla.abrir('/solicitudes/nueva', 'ASESOR', { ...RED, ...mas });
  await p.llenar('cedula', '1100000007');
  p.uno('[name=cedula]').dispatchEvent(new Event('input', { bubbles: true }));
  return p;
}

beforeEach(() => sessionStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('solicitudes sin terminar al cerrarse la sesión', () => {
  it('salir antes de que se guarde solo no deja nada, ni siquiera lo de otra persona', async () => {
    const p = await escribiendo();
    sessionStorage.setItem(`${PREFIJO}otra`, '[{"id":"x"}]');
    sessionStorage.setItem(`${PREFIJO}anonimo`, '[{"id":"y"}]');
    await p.pulsar('Cerrar sesión');
    await p.reposo(1000); // más de lo que tarda el guardado automático
    expect(p.url).toBe('/ingreso');
    expect(guardados()).toEqual([]);
  });

  it('una sesión que el servidor rechaza borra lo ya guardado', async () => {
    const p = await escribiendo();
    await p.reposo(900);
    expect(guardados()).toEqual([`${PREFIJO}asesor`]);
    p.respuestas['GET /panel'] = fallo(401);
    await p.ir('/panel');
    await vi.waitFor(() => expect(p.url).toBe('/ingreso?vencida=1'), 3000);
    await p.reposo(1000);
    expect(guardados()).toEqual([]);
  });

  it('cerrarla en otra pestaña la cierra también aquí y borra lo escrito', async () => {
    const p = await escribiendo();
    await p.reposo(900);
    salirEnOtraPestana('otra');
    await p.reposo(100);
    expect(p.url).toContain('/solicitudes/nueva'); // la sesión de otra persona no afecta a esta
    salirEnOtraPestana('asesor');
    await vi.waitFor(() => expect(p.url).toBe('/ingreso?cerrada=1'), 3000);
    await p.reposo(1000);
    expect(p.texto).toContain('Cerraste tu sesión en otra pestaña.');
    expect(sessionStorage.getItem('pjl.web.sesion')).toBeNull();
    expect(guardados()).toEqual([]);
  });

  it('salir avisa a las demás pestañas', async () => {
    const avisos: unknown[] = [];
    const otra = new BroadcastChannel(SALIDAS);
    otra.onmessage = (e) => avisos.push(e.data);
    const p = await Pantalla.abrir('/panel', 'ASESOR', RED);
    await p.pulsar('Cerrar sesión');
    await vi.waitFor(() => expect(avisos).toEqual(['asesor']));
    otra.close();
  });

  it('abrir la aplicación sin una sesión vigente borra lo que hubiera quedado', async () => {
    sessionStorage.setItem(`${PREFIJO}asesor`, '[{"id":"x"}]');
    await Pantalla.abrir('/ingreso', null, RED);
    expect(guardados()).toEqual([]);
  });
});

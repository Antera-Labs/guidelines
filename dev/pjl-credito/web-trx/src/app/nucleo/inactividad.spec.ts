import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Pantalla, fallo } from '../../pruebas/soporte';
import { INACTIVIDAD_MIN } from './inactividad';

const MIN = 60_000;
const PANEL = { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] };
const BASE = { 'GET /panel': PANEL, 'GET /auth/demo': fallo(404), 'POST /auth/salir': null };
const leer = () => JSON.parse(sessionStorage.getItem('pjl.web.sesion') ?? 'null');

/** Adelanta el reloj sin mover los temporizadores, como en una pestaña oculta. */
const pasan = (ms: number) => vi.setSystemTime(Date.now() + ms);
const volver = async (p: Pantalla) => {
  document.dispatchEvent(new Event('visibilitychange'));
  await p.reposo(20);
};
const tocar = () => window.dispatchEvent(new Event('pointerdown'));

function conSesion(dura = 15 * MIN) {
  sessionStorage.setItem(
    'pjl.web.sesion',
    JSON.stringify({
      token: 'viejo',
      usuario: { usuario: 'asesor', nombre: 'Ana Prueba', rol: 'ASESOR', agencia: 'Matriz' },
      expira: Date.now() + dura,
      dura,
    }),
  );
}

beforeEach(() => {
  sessionStorage.clear();
  vi.useFakeTimers({ toFake: ['Date'] });
});
afterEach(() => vi.useRealTimers());

describe('sesión sin uso', () => {
  it('se cierra en el navegador y en el servidor, y lo explica', async () => {
    conSesion();
    const p = await Pantalla.abrir('/panel', null, { ...BASE });
    pasan(INACTIVIDAD_MIN * MIN);
    tocar(); // un gesto al volver no la revive
    await vi.waitFor(() => expect(p.url).toBe('/ingreso?inactiva=1'), 3000);
    await p.reposo();
    expect(p.texto).toContain(`no la usaste durante ${INACTIVIDAD_MIN} minutos`);
    expect(p.enviada('POST /auth/salir').autorizacion).toBe('Bearer viejo');
    expect(leer()).toBeNull();
  });

  it('avisa antes y deja seguir', async () => {
    conSesion();
    const p = await Pantalla.abrir('/panel', null, { ...BASE });
    pasan((INACTIVIDAD_MIN - 0.5) * MIN);
    await volver(p);
    expect(p.uno('[role=alertdialog]').textContent).toContain('¿Sigues trabajando?');
    await p.pulsar('Seguir trabajando');
    expect(p.raiz.querySelector('[role=alertdialog]')).toBeNull();
    pasan(2 * MIN);
    await volver(p);
    expect(p.url).toBe('/panel');
  });

  it('guarda la solicitud abierta antes de cerrar y la recupera al volver', async () => {
    conSesion();
    const p = await Pantalla.abrir('/solicitudes/nueva', null, {
      ...BASE,
      'GET /catalogos/productos': [],
    });
    await p.llenar('cedula', '1100000007');
    p.uno('[name=cedula]').dispatchEvent(new Event('input', { bubbles: true }));
    pasan(INACTIVIDAD_MIN * MIN);
    await volver(p);
    await vi.waitFor(() => expect(p.url).toBe('/ingreso?inactiva=1'), 3000);
    const guardados = JSON.parse(sessionStorage.getItem('pjl.web.borradores.asesor') ?? '[]');
    expect(JSON.stringify(guardados)).toContain('1100000007');
    expect(sessionStorage.getItem('pjl.web.borradores.anonimo')).toBeNull();
  });

  it('renueva el token solo si la persona trabajó', async () => {
    conSesion();
    const p = await Pantalla.abrir('/panel', null, {
      ...BASE,
      'POST /auth/renovar': { token: 'nuevo', expiraEn: 900 },
    });
    pasan(8 * MIN);
    await volver(p);
    expect(p.veces('POST /auth/renovar')).toBe(0);
    tocar();
    await volver(p);
    expect(p.enviada('POST /auth/renovar').autorizacion).toBe('Bearer viejo');
    expect(leer().token).toBe('nuevo');
    await volver(p);
    expect(p.veces('POST /auth/renovar')).toBe(1);
  });
});

it('la pantalla de carga informa otro ingreso reciente de la cuenta', async () => {
  const p = await Pantalla.abrir('/ingreso', null, {
    ...BASE,
    'GET /auth/yo': {},
    'POST /auth/login': {
      token: 'nuevo',
      expiraEn: 900,
      usuario: { usuario: 'asesor', nombre: 'Ana', rol: 'ASESOR', agencia: 'Matriz' },
      ingresoAnterior: '2026-12-30T10:15:00',
    },
  });
  await p.llenar('usuario', 'asesor');
  await p.llenar('clave', 'x');
  await p.pulsar('Ingresar');
  await p.reposo(100);
  expect(p.texto).toContain('tuvo otro ingreso el 30 dic');
});

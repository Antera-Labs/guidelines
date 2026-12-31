import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App, cerrarApps, fallo } from './soporte';

const SESION = 'pjl.movil.sesion';
const MIN = 60_000;
const leer = () => JSON.parse(sessionStorage.getItem(SESION) ?? 'null');
const BASE = {
  'GET /movil/inicio': fallo(404),
  'GET /auth/demo': fallo(404),
  'POST /auth/salir': {},
};

/** Adelanta el reloj sin mover los temporizadores: es lo que pasa con el teléfono en segundo plano. */
const pasan = (ms: number) => vi.setSystemTime(Date.now() + ms);
const volver = () => document.dispatchEvent(new Event('visibilitychange'));
const tocar = () => window.dispatchEvent(new Event('pointerdown'));

function conSesion(dura = 15 * MIN) {
  sessionStorage.setItem(
    SESION,
    JSON.stringify({ token: 'viejo', usuario: {}, expira: Date.now() + dura, dura }),
  );
}

beforeEach(() => {
  sessionStorage.clear();
  vi.useFakeTimers({ toFake: ['Date'] });
});
afterEach(async () => {
  await cerrarApps();
  vi.useRealTimers();
});

describe('sesión sin uso', () => {
  it('a los 2 minutos se cierra en el teléfono y en el servidor, y lo explica', async () => {
    conSesion();
    sessionStorage.setItem('pjl.movil.pago.5', '{"clave":"c","monto":112}');
    const app = await App.abrir('/simulador', BASE, false);
    pasan(2 * MIN);
    volver(); // vuelve de segundo plano: no espera al temporizador ni avisa
    await app.ver('no usaste la app durante 2 minutos');
    expect(leer()).toBeNull();
    expect(app.enviada('POST /auth/salir').autorizacion).toBe('Bearer viejo');
    // El pago por confirmar se conserva para repetirlo con la misma clave
    expect(sessionStorage.getItem('pjl.movil.pago.5')).toContain('"clave":"c"');
  });

  it('un toque al volver no revive una sesión que ya debía estar cerrada', async () => {
    conSesion();
    const app = await App.abrir('/simulador', BASE, false);
    pasan(3 * MIN);
    tocar();
    await app.ver('no usaste la app');
    expect(leer()).toBeNull();
  });

  it('avisa antes de cerrar y deja seguir', async () => {
    conSesion();
    const app = await App.abrir('/simulador', BASE, false);
    pasan(1.8 * MIN);
    volver();
    await app.ver('¿Sigues ahí?');
    expect(app.uno('[role=alertdialog]').contains(document.activeElement)).toBe(true);
    tocar(); // un toque fuera del botón no cuenta
    expect(app.texto).toContain('¿Sigues ahí?');
    await app.pulsar('Seguir en la app');
    expect(app.texto).not.toContain('¿Sigues ahí?');
    pasan(1.5 * MIN);
    volver();
    await app.reposo();
    expect(leer()?.token).toBe('viejo');
  });

  it('al recargar cuenta el tiempo que estuvo sin uso', async () => {
    conSesion();
    sessionStorage.setItem('pjl.movil.actividad', String(Date.now() - 5 * MIN));
    const app = await App.abrir('/simulador', BASE, false);
    await app.ver('no usaste la app');
  });

  it('un envío en curso termina antes de cerrar', async () => {
    conSesion();
    let responder: (v: unknown) => void = () => undefined;
    const app = await App.abrir(
      '/simulador',
      { ...BASE, 'POST /movil/creditos/5/pagos': () => new Promise((r) => (responder = r)) },
      false,
    );
    const { api } = await import('../api');
    const pago = api('/movil/creditos/5/pagos', { cuerpo: { monto: 1 } });
    pasan(3 * MIN);
    volver();
    expect(leer()?.token).toBe('viejo');
    responder({ referencia: 'R1' });
    await expect(pago).resolves.toEqual({ referencia: 'R1' });
    volver();
    await app.ver('no usaste la app');
  });
});

describe('renovación', () => {
  it('renueva solo si la persona usó la app', async () => {
    conSesion(3 * MIN);
    const app = await App.abrir(
      '/simulador',
      { ...BASE, 'POST /auth/renovar': { token: 'nuevo', expiraEn: 900 } },
      false,
    );
    pasan(1.2 * MIN);
    tocar();
    expect(app.veces('POST /auth/renovar')).toBe(0); // aún le queda más de la mitad
    pasan(0.5 * MIN);
    volver();
    await vi.waitFor(() => expect(leer()?.token).toBe('nuevo'));
    expect(app.enviada('POST /auth/renovar').autorizacion).toBe('Bearer viejo');
    expect(leer().expira - Date.now()).toBeGreaterThan(14 * MIN);
    volver();
    expect(app.veces('POST /auth/renovar')).toBe(1);
  });

  it('deja de pedirla cuando el servidor ya no alarga la sesión', async () => {
    conSesion(3 * MIN);
    const app = await App.abrir(
      '/simulador',
      { ...BASE, 'POST /auth/renovar': { token: 'nuevo', expiraEn: 70 } },
      false,
    );
    pasan(1.6 * MIN);
    tocar();
    volver();
    await vi.waitFor(() => expect(leer()?.token).toBe('nuevo'));
    pasan(0.8 * MIN);
    tocar();
    await app.reposo();
    expect(app.veces('POST /auth/renovar')).toBe(1);
  });
});

it('al ingresar muestra el ingreso anterior y al salir cierra en el servidor', async () => {
  const app = await App.abrir(
    '/ingreso',
    {
      ...BASE,
      'POST /auth/login': {
        token: 'nuevo',
        expiraEn: 900,
        usuario: { nombre: 'Luz' },
        ingresoAnterior: '2026-12-30T10:15:00',
      },
    },
    false,
  );
  // Restos de una sesión de hace rato no cierran la nueva
  sessionStorage.setItem('pjl.movil.actividad', String(Date.now() - 60 * MIN));
  await app.llenar('Cédula', '1100000007');
  await app.llenar('Clave', 'x');
  await app.pulsar('Ingresar');
  await app.ver('Tu cuenta tuvo otro ingreso el 30 dic');
  expect(leer()?.token).toBe('nuevo');
  const { salir } = await import('../componentes/Base');
  salir(() => undefined);
  await app.reposo();
  expect(app.enviada('POST /auth/salir').autorizacion).toBe('Bearer nuevo');
  expect(leer()).toBeNull();
});

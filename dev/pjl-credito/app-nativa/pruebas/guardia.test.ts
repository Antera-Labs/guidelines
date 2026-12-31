import assert from 'node:assert/strict';
import { test } from 'node:test';
import { crearAlmacen, type Llavero } from '../src/nucleo/almacen.ts';
import { crearCliente } from '../src/nucleo/clienteApi.ts';
import { crearGuardia, INACTIVIDAD_MS } from '../src/nucleo/guardia.ts';

const jwt = (n: number) => `eyJhbGciOiJSUzI1NiJ9.c2VzaW9u${n}.ZmlybWE`;
const MIN = 60_000;

/** Guardia real sobre un reloj, un llavero y un core-api de prueba. */
async function preparar() {
  const p = {
    reloj: 1_000_000,
    valor: null as string | null,
    pedidas: [] as string[],
    cierres: [] as string[],
    renovar: async (): Promise<{ status: number; cuerpo?: unknown }> => ({ status: 200, cuerpo: { token: jwt(p.pedidas.length + 1), expiraEn: 900 } }),
  };
  const llavero: Llavero = {
    async guardar(v) { p.valor = v; },
    async leer() { return p.valor; },
    async borrar() { p.valor = null; },
  };
  const almacen = crearAlmacen(llavero, () => p.reloj);
  const llamar = crearCliente({
    base: 'https://socio.pjl-credito.coop/api/v1',
    almacen,
    generarId: () => 'corr-12345678',
    alVencerSesion: () => guardia.vencida(),
    fetch: async (url) => {
      const ruta = new URL(url).pathname.replace('/api/v1', '');
      p.pedidas.push(ruta);
      const r = ruta === '/auth/renovar' ? await p.renovar() : { status: 204 };
      return { status: r.status, ok: r.status < 400, json: async () => ('cuerpo' in r ? r.cuerpo : null) };
    },
  });
  const guardia = crearGuardia({ llamar, almacen, alCerrar: (motivo) => p.cierres.push(motivo), ahora: () => p.reloj });
  await almacen.guardarToken(jwt(1), 900);
  guardia.iniciar(900);
  /** Avanza el reloj usando la app cada minuto. */
  const usarDurante = async (minutos: number) => {
    for (let i = 0; i < minutos; i++) {
      p.reloj += MIN;
      guardia.usar();
      await guardia.revisar();
    }
  };
  return { p, almacen, guardia, usarDurante };
}

test('guardia: en uso, el token se renueva pasada la mitad de su vida', async () => {
  const { p, almacen, usarDurante } = await preparar();
  await usarDurante(7);
  assert.deepEqual(p.pedidas, []);
  await usarDurante(23);
  assert.equal(p.pedidas.filter((r) => r === '/auth/renovar').length, 3);
  assert.notEqual(await almacen.leerToken(), jwt(1));
  assert.deepEqual(p.cierres, []);
});

test('guardia: dos minutos sin uso cierran la sesión en el servidor y en el teléfono, y un toque tardío no la revive', async () => {
  const { p, guardia } = await preparar();
  p.reloj += INACTIVIDAD_MS - 1;
  await guardia.revisar();
  assert.deepEqual(p.cierres, []);
  p.reloj += 1;
  guardia.usar();
  await guardia.revisar();
  assert.deepEqual([p.pedidas, p.valor, p.cierres], [['/auth/salir'], null, ['inactiva']]);
  await guardia.revisar();
  assert.equal(p.cierres.length, 1);
});

test('guardia: una renovación que llega después de salir no deja un token guardado', async () => {
  const { p, guardia, usarDurante } = await preparar();
  await usarDurante(7);
  let responder = () => {};
  p.renovar = () => new Promise((r) => { responder = () => r({ status: 200, cuerpo: { token: jwt(99), expiraEn: 900 } }); });
  p.reloj += MIN;
  guardia.usar();
  const enCurso = guardia.revisar();
  await new Promise((r) => setImmediate(r));
  await guardia.salir();
  responder();
  await enCurso;
  assert.deepEqual([p.valor, p.cierres], [null, ['salir']]);
});

test('guardia: si renovar falla se reintenta; si el servidor ya cerró la sesión, termina', async () => {
  const { p, guardia, usarDurante } = await preparar();
  p.renovar = async () => { throw new Error('sin red'); };
  await usarDurante(9);
  assert.equal(p.pedidas.length, 2);
  assert.deepEqual(p.cierres, []);
  p.renovar = async () => ({ status: 401 });
  p.reloj += MIN;
  guardia.usar();
  await guardia.revisar();
  assert.deepEqual([p.valor, p.cierres], [null, ['vencida']]);
});

test('guardia: al llegar a la duración máxima deja de renovar y la sesión vence', async () => {
  const { p, usarDurante } = await preparar();
  p.renovar = async () => ({ status: 200, cuerpo: { token: jwt(2), expiraEn: 7 * 60 } });
  await usarDurante(14);
  assert.equal(p.pedidas.filter((r) => r === '/auth/renovar').length, 1);
  assert.deepEqual(p.cierres, []);
  await usarDurante(1);
  assert.deepEqual(p.cierres, ['vencida']);
});

import assert from 'node:assert/strict';
import { test } from 'node:test';
import { crearAlmacen, type Llavero } from '../src/nucleo/almacen.ts';
import { crearCliente } from '../src/nucleo/clienteApi.ts';
import { crearGuardia, INACTIVIDAD_MS } from '../src/nucleo/guardia.ts';
import { descartarSesionAnterior } from '../src/nucleo/sesion.ts';

const jwt = (n: number) => `eyJhbGciOiJSUzI1NiJ9.c2VzaW9u${n}.ZmlybWE`;
const MIN = 60_000;

interface Respuesta {
  status: number;
  cuerpo?: unknown;
  cabeceras?: Record<string, string>;
}
const ingreso = (n: number, extra: object = {}) => async (): Promise<Respuesta> => ({
  status: 200,
  cuerpo: { token: jwt(n), expiraEn: 900, usuario: { usuario: 'socio1', nombre: 'Ana', rol: 'SOCIO', agencia: 'Loja', idSocio: 5 }, ...extra },
});
/** Respuesta que la prueba entrega cuando quiere. */
function retenida(r: Respuesta) {
  let soltar = () => {};
  const promesa = new Promise<Respuesta>((ok) => { soltar = () => ok(r); });
  return { responder: () => promesa, soltar: () => soltar() };
}
const pasar = () => new Promise((r) => setImmediate(r));

/** Guardia real sobre un reloj, un llavero y un core-api de prueba. */
async function preparar() {
  const p = {
    reloj: 1_000_000,
    valor: null as string | null,
    pedidas: [] as string[],
    cierres: [] as string[],
    renovar: async (): Promise<Respuesta> => ({ status: 200, cuerpo: { token: jwt(p.pedidas.length + 1), expiraEn: 900 } }),
    /** Respuestas de otras rutas; sin ellas, 204. */
    rutas: {} as Record<string, () => Promise<Respuesta>>,
    enviados: [] as (string | undefined)[],
    /** Veces que el llavero pidió la huella. Con `sinHuella`, además falla, como en segundo plano o al cancelar. */
    huellas: 0,
    sinHuella: false,
  };
  const pedirHuella = () => {
    p.huellas++;
    if (p.sinHuella) throw new Error('huella cancelada');
  };
  const llavero: Llavero = {
    async guardar(v) { pedirHuella(); p.valor = v; },
    async leer() { if (p.valor) pedirHuella(); return p.valor; },
    async borrar() { p.valor = null; },
  };
  const almacen = crearAlmacen(llavero, () => p.reloj);
  const llamar = crearCliente({
    base: 'https://socio.pjl-credito.coop/api/v1',
    almacen,
    generarId: () => 'corr-12345678',
    alVencerSesion: () => guardia.vencida(),
    alVencerClave: () => guardia.claveVencida(),
    fetch: async (url, init) => {
      const ruta = new URL(url).pathname.replace('/api/v1', '');
      p.pedidas.push(ruta);
      p.enviados.push(init.headers.Authorization);
      const r: Respuesta = ruta === '/auth/renovar' ? await p.renovar() : ((await p.rutas[ruta]?.()) ?? { status: 204 });
      return { status: r.status, ok: r.status < 400, headers: { get: (n) => r.cabeceras?.[n] ?? null }, json: async () => r.cuerpo ?? null };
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
  return { p, almacen, llamar, guardia, usarDurante };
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

test('guardia: ingresar espera al cierre anterior, y el cierre no toca la sesión nueva', async () => {
  const { p, guardia, almacen } = await preparar();
  const salida = retenida({ status: 204 });
  p.rutas['/auth/salir'] = salida.responder;
  p.rutas['/auth/login'] = ingreso(2);
  const cierre = guardia.salir();
  const nuevo = guardia.ingresar('socio1', 'clave-de-prueba');
  await pasar();
  assert.deepEqual(p.pedidas, ['/auth/salir']);
  salida.soltar();
  await Promise.all([cierre, nuevo]);
  assert.deepEqual(p.pedidas, ['/auth/salir', '/auth/login']);
  assert.equal(await almacen.leerToken(), jwt(2));
});

test('guardia: un 401 que llega tarde, de la sesión anterior, no cierra la nueva', async () => {
  const { p, guardia, almacen, llamar } = await preparar();
  const lenta = retenida({ status: 401 });
  p.rutas['/movil/inicio'] = lenta.responder;
  p.rutas['/auth/login'] = ingreso(2);
  const vieja = assert.rejects(llamar('GET /movil/inicio'));
  await pasar();
  await guardia.salir();
  await guardia.ingresar('socio1', 'clave-de-prueba');
  lenta.soltar();
  await vieja;
  assert.deepEqual([p.cierres, await almacen.leerToken()], [['salir'], jwt(2)]);
});

test('guardia: una sola renovación a la vez, aunque tarde más que el reintento', async () => {
  const { p, guardia, usarDurante } = await preparar();
  await usarDurante(7);
  const lenta = retenida({ status: 200, cuerpo: { token: jwt(2), expiraEn: 900 } });
  p.renovar = lenta.responder;
  p.reloj += MIN;
  guardia.usar();
  const primera = guardia.revisar();
  await pasar();
  p.reloj += 30_000;
  const segunda = guardia.revisar();
  await pasar();
  assert.deepEqual(p.pedidas, ['/auth/renovar']);
  lenta.soltar();
  await Promise.all([primera, segunda]);
});

test('guardia: con un pago en curso no cierra por inactividad y el toque no pasa; al terminar, cierra', async () => {
  const { p, guardia, llamar } = await preparar();
  const pago = retenida({ status: 204 });
  p.rutas['/movil/creditos/1/pagos'] = pago.responder;
  const enCurso = llamar('POST /movil/creditos/{id}/pagos', { id: 1 }, { monto: 10 });
  await pasar();
  p.reloj += INACTIVIDAD_MS;
  assert.equal(guardia.usar(), false);
  await guardia.revisar();
  assert.deepEqual(p.cierres, []);
  pago.soltar();
  await enCurso;
  await guardia.revisar();
  assert.deepEqual(p.cierres, ['inactiva']);
});

test('guardia: renovar y cerrar no piden la huella ni dependen de ella', async () => {
  const { p, guardia, almacen, usarDurante } = await preparar();
  p.huellas = 0;
  p.sinHuella = true;
  await usarDurante(8);
  assert.equal(p.pedidas.filter((r) => r === '/auth/renovar').length, 1);
  const renovado = await almacen.leerToken();
  assert.notEqual(renovado, jwt(1));
  p.reloj += INACTIVIDAD_MS;
  await guardia.revisar();
  assert.equal(p.enviados.at(-1), `Bearer ${renovado}`);
  assert.deepEqual([p.huellas, p.valor, p.cierres], [0, null, ['inactiva']]);
  assert.equal(await almacen.leerToken(), null);
});

test('guardia: solo revisa al volver al frente, y un token vencido se trata antes que la inactividad', async () => {
  const { p, guardia } = await preparar();
  p.reloj += 16 * MIN;
  await guardia.alCambiarApp('background');
  await guardia.alCambiarApp('inactive');
  assert.deepEqual(p.cierres, []);
  await guardia.alCambiarApp('active');
  assert.deepEqual([p.cierres, p.pedidas, p.valor], [['vencida'], [], null]);
});

test('guardia: un toque con la inactividad cumplida cierra de inmediato y no pasa al control', async () => {
  const { p, guardia } = await preparar();
  assert.equal(guardia.usar(), true);
  p.reloj += INACTIVIDAD_MS + 500;
  assert.equal(guardia.usar(), false);
  assert.deepEqual(p.cierres, ['inactiva']);
});

test('arranque: si el llavero no puede borrar, la app sigue y no entrega el token anterior', async () => {
  const llavero: Llavero = {
    async guardar() {},
    async leer() { return JSON.stringify({ token: jwt(1), expira: Date.now() + MIN }); },
    async borrar() { throw new Error('llavero no disponible'); },
  };
  const almacen = crearAlmacen(llavero);
  await descartarSesionAnterior(almacen);
  assert.equal(await almacen.leerToken(), null);
});

test('ingreso: dos toques seguidos piden una sola sesión', async () => {
  const { p, guardia } = await preparar();
  await guardia.salir();
  p.pedidas.length = 0;
  p.rutas['/auth/login'] = ingreso(2);
  await Promise.all([guardia.ingresar('socio1', 'x'), guardia.ingresar('socio1', 'x')]);
  assert.deepEqual(p.pedidas, ['/auth/login']);
});

test('clave vencida al ingresar: no abre sesión y manda a la app web', async () => {
  const { p, guardia } = await preparar();
  await guardia.salir();
  p.rutas['/auth/login'] = ingreso(2, { debeCambiarClave: true });
  await assert.rejects(guardia.ingresar('socio1', 'x'), /app web/);
  assert.equal(p.valor, null);
});

test('clave vencida con la sesión abierta: la cierra una vez y no reintenta renovar', async () => {
  const { p, usarDurante } = await preparar();
  p.renovar = async () => ({ status: 403, cuerpo: { codigo: 'CLAVE_VENCIDA', detail: 'Tu clave venció.' } });
  await usarDurante(12);
  assert.deepEqual([p.pedidas, p.cierres, p.valor], [['/auth/renovar', '/auth/salir'], ['clave'], null]);
});

test('cliente: 401 NO_AUTORIZADO no cierra la sesión y 429 dice cuánto esperar', async () => {
  const { p, almacen, llamar } = await preparar();
  p.rutas['/movil/alias'] = async () => ({ status: 401, cuerpo: { codigo: 'NO_AUTORIZADO', detail: 'Clave incorrecta.' } });
  p.rutas['/movil/inicio'] = async () => ({ status: 429, cabeceras: { 'Retry-After': '300' } });
  await assert.rejects(llamar('PUT /movil/alias', {}, {}), /Clave incorrecta/);
  assert.deepEqual([p.cierres, await almacen.leerToken()], [[], jwt(1)]);
  await assert.rejects(llamar('GET /movil/inicio'), /Espera 5 minutos/);
});

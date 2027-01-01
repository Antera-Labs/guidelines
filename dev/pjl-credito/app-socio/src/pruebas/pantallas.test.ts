import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App, cerrarApps, fallo, falloCon } from './soporte';
import configuracion from '../../nginx.conf?raw';

const CREDITO = {
  idCredito: 5,
  numeroOperacion: 'OP-5',
  producto: 'Consumo',
  plazoMeses: 12,
  cuotaMensual: 112,
  cuotasPagadas: 1,
  saldoCapital: 900,
  diasMora: 0,
  montoVencido: 0,
  proximoVencimiento: '2027-01-15',
  estado: 'VIGENTE',
};
const INICIO = {
  socio: { nombres: 'Luz', apellidos: 'Prueba', numeroSocio: '1', agencia: 'Matriz' },
  cuentas: [{ numero: '2201000001', tipo: 'AHORRO_VISTA', nombre: 'Ahorro', saldo: 300 }],
  creditos: [CREDITO],
  solicitudes: [],
  consentimiento: null,
  avisos: [],
};
const cuota = (numero: number, pendiente: number) => ({
  idCuota: numero,
  numero,
  estado: 'PENDIENTE',
  pendiente,
});
const detalle = (...tabla: object[]) => ({ ...CREDITO, pagos: [], tabla });
const PAGO = 'POST /movil/creditos/5/pagos';
const BASE = {
  'GET /movil/inicio': INICIO,
  'GET /movil/avisos': [],
  'GET /auth/yo': {},
  'GET /movil/creditos/5': detalle(cuota(2, 112)),
};
/** Respuesta que la prueba entrega cuando quiere. */
function retenida(valor: unknown) {
  let soltar = () => {};
  const promesa = new Promise((ok) => (soltar = () => ok(valor)));
  return { responder: () => promesa, soltar: () => soltar() };
}

beforeEach(() => sessionStorage.clear());
afterEach(async () => {
  await cerrarApps();
  vi.unstubAllGlobals();
});

describe('hoja de pago', () => {
  it('al reabrirla muestra la cuota siguiente, no el comprobante anterior', async () => {
    const app = await App.abrir('/creditos/5', {
      ...BASE,
      [PAGO]: { monto: 112, referencia: 'APP-1' },
    });
    await vi.waitFor(() => app.uno('.cab-credito button'));
    app.uno('.cab-credito button').focus(); // como al pulsarlo con el teclado
    await app.pulsar('Pagar cuota');
    await app.ver('Pagar $112.00');
    app.respuestas['GET /movil/creditos/5'] = detalle(cuota(3, 95));
    await app.pulsar('Pagar $112.00');
    await app.ver('Comprobante APP-1');
    await app.pulsar('Listo');
    expect(app.raiz.querySelector('[role=dialog]')).toBeNull();
    expect(document.activeElement).toBe(app.uno('.cab-credito button')); // vuelve al botón que la abrió
    await app.pulsar('Pagar cuota');
    await app.ver('Pagar $95.00');
    expect(app.texto).not.toContain('Comprobante APP-1');
  });

  it('cerrada y reabierta con el pago en camino, no deja enviar otro', async () => {
    const envio = retenida({ monto: 112, referencia: 'APP-1' });
    const app = await App.abrir('/creditos/5', { ...BASE, [PAGO]: envio.responder });
    await app.pulsar('Pagar cuota');
    await app.pulsar('Pagar $112.00');
    await app.pulsar('Cerrar');
    await app.pulsar('Pagar cuota');
    await app.ver('Procesando pago…');
    const boton = [...app.raiz.querySelectorAll('button')].find((b) =>
      b.textContent?.includes('Procesando pago…'),
    );
    expect(boton?.disabled).toBe(true);
    envio.soltar();
    await app.ver('Pago registrado.');
    expect(app.veces(PAGO)).toBe(1);
  });

  it('sin el detalle del crédito no propone un monto: explica el error y permite reintentar', async () => {
    const app = await App.abrir('/', { ...BASE, 'GET /movil/creditos/5': fallo(503) });
    await app.pulsar('Pagar cuota');
    await app.ver('No pudimos consultar cuánto debes pagar.');
    expect(app.texto).not.toContain('Total a pagar');
    app.respuestas['GET /movil/creditos/5'] = detalle(cuota(2, 95));
    await app.pulsar('Reintentar');
    await app.ver('Pagar $95.00');
  });

  it('si la clave del pago ya se usó con otro monto, lo explica y vuelve a consultar antes de cobrar', async () => {
    const app = await App.abrir('/creditos/5', {
      ...BASE,
      [PAGO]: fallo(422, 'La clave ya se usó con otro monto.', 'CLAVE_REUTILIZADA'),
    });
    await app.pulsar('Pagar cuota');
    await app.ver('Pagar $112.00');
    const consulta = retenida(detalle(cuota(3, 95)));
    app.respuestas['GET /movil/creditos/5'] = consulta.responder;
    await app.pulsar('Pagar $112.00');
    await app.ver('Ya enviaste un pago con otro monto.');
    const boton = () => app.uno<HTMLButtonElement>('.hoja .btn-grande');
    expect(boton().disabled).toBe(true);
    const primera = app.enviada(PAGO).idempotencia;
    consulta.soltar();
    await app.ver('Pagar $95.00');
    expect(boton().disabled).toBe(false);
    app.respuestas[PAGO] = { monto: 95, referencia: 'APP-2' };
    await app.pulsar('Pagar $95.00');
    await app.ver('Comprobante APP-2');
    expect(app.enviada(PAGO).idempotencia).not.toBe(primera);
  });

  it('un cobro por confirmar de otro monto no reutiliza la clave guardada', async () => {
    sessionStorage.setItem('pjl.movil.pago.5', JSON.stringify({ clave: 'propia', monto: 90 }));
    const app = await App.abrir('/creditos/5', {
      ...BASE,
      'GET /movil/creditos/5': {
        ...detalle(cuota(2, 90)),
        pagoPorConfirmar: { monto: 112, estado: 'POR_CONFIRMAR' },
      },
      [PAGO]: { monto: 112, referencia: 'APP-1' },
    });
    await app.pulsar('Pagar cuota');
    await app.pulsar('Confirmar pago de $112.00');
    await app.ver('Comprobante APP-1');
    expect(app.enviada(PAGO).idempotencia).not.toBe('propia');
  });
});

describe('avisos no disponibles', () => {
  it('el inicio lo dice, permite reintentar y el resto sigue funcionando', async () => {
    const app = await App.abrir('/', {
      ...BASE,
      'GET /movil/inicio': { ...INICIO, avisosDisponibles: false },
    });
    await app.ver('No se pudieron cargar tus avisos');
    expect(app.texto).toContain('Hola, Luz');
    expect(app.texto).toContain('Tus cuentas');
    expect(app.texto).toContain('Próxima cuota');
    app.respuestas['GET /movil/inicio'] = {
      ...INICIO,
      avisosDisponibles: true,
      avisos: [{ id: 'a', tipo: 'X', titulo: 'Nunca pedimos tu clave', texto: 'Cuídala.' }],
    };
    await app.pulsar('Reintentar');
    await app.ver('Nunca pedimos tu clave');
    expect(app.texto).not.toContain('No se pudieron cargar tus avisos');
  });
});

describe('solicitud', () => {
  // Como la entrega el servidor: sin puntajes, sin IP y sin el motivo de una revisión
  const SOLICITUD = {
    idSolicitud: 9,
    numero: 'SC-9',
    producto: 'Consumo',
    montoSolicitado: 900,
    plazoMeses: 12,
    idEtapa: 1,
    idSubetapa: '1.2',
    estado: 'EN_PROCESO',
    documentos: [],
    lineaTiempo: [{ idHistorial: 1, evento: 'Solicitud creada', fecha: '2026-12-01' }],
  };
  const KYC = 'POST /movil/solicitudes/9/kyc';

  it('un caso en revisión se muestra sin score ni motivo, también al verificar la identidad', async () => {
    const app = await App.abrir('/solicitudes/9', {
      'GET /movil/solicitudes/9': SOLICITUD,
      [KYC]: falloCon(422, {
        codigo: 'REVISION_CUMPLIMIENTO',
        mensaje: 'Tu solicitud necesita una revisión adicional.',
      }),
    });
    await app.llenar('Código dactilar', 'V1234E5678');
    app.respuestas['GET /movil/solicitudes/9'] = { ...SOLICITUD, estado: 'BLOQUEADA' };
    await app.pulsar('Verificar mis datos');
    await app.ver('Tu solicitud está en revisión');
    expect(app.texto).toContain('Tu solicitud necesita una revisión adicional.');
    expect(app.texto).not.toMatch(/respondió 422|lista|score|undefined|NaN/i);
  });

  it('no promete un cifrado de los documentos que la app no puede asegurar', async () => {
    const app = await App.abrir('/solicitudes/9', {
      'GET /movil/solicitudes/9': { ...SOLICITUD, idSubetapa: '1.3' },
    });
    await app.ver('Sube tus documentos');
    expect(app.texto).not.toMatch(/cifrad/i);
  });
});

describe('respuestas fuera de orden', () => {
  it('el simulador muestra la última simulación pedida', async () => {
    const producto = {
      id: 7,
      nombre: 'Consumo',
      segmento: 'CONSUMO',
      montoMinimo: 500,
      montoMaximo: 8000,
      plazoMaximoMeses: 48,
      requisitos: [],
    };
    const lenta = retenida({ cuota: 11 });
    const app = await App.abrir(
      '/simulador',
      {
        'GET /info/productos': { meta: {}, productos: [producto] },
        'POST /info/simulacion': lenta.responder,
      },
      false,
    );
    await vi.waitFor(() => expect(app.veces('POST /info/simulacion')).toBe(1));
    app.respuestas['POST /info/simulacion'] = { cuota: 22 };
    await app.llenar('Monto', 900);
    await app.ver('$22.00');
    lenta.soltar();
    await app.reposo();
    expect(app.texto).toContain('$22.00');
    expect(app.texto).not.toContain('$11.00');
  });
});

it('el perfil no dice que faltan autorizaciones si no las pudo consultar', async () => {
  const app = await App.abrir('/perfil', { ...BASE, 'GET /movil/consentimientos': fallo(503) });
  await app.ver('El servidor respondió 503.');
  expect(app.texto).not.toContain('No has firmado autorizaciones');
});

it('la política de contenido no admite estilos en línea', () => {
  const csp = /Content-Security-Policy "([^"]+)"/.exec(configuracion)![1];
  expect(csp).toContain("style-src 'self';");
  expect(csp).not.toContain('unsafe-inline');
});

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App, cerrarApps, fallo } from './soporte';
import { AVISO } from './textos';

const INICIO = {
  socio: { nombres: 'Luz', apellidos: 'Prueba', celular: '0990000000', correo: 'luz@ejemplo.test' },
  cuentas: [
    { numero: '2201000001', tipo: 'AHORRO_VISTA', nombre: 'Ahorro a la vista', saldo: 300 },
  ],
  creditos: [],
  solicitudes: [],
  consentimiento: null,
  avisos: [],
};

beforeEach(() => sessionStorage.clear());
afterEach(async () => {
  await cerrarApps();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('aviso de privacidad', () => {
  it('se lee sin sesión y está enlazado en el ingreso', async () => {
    const app = await App.abrir('/ingreso', { 'GET /textos/AVISO': AVISO }, false);
    await app.pulsar('Aviso de privacidad');
    await app.ver('Usamos tus datos para evaluar tu crédito.');
    expect(location.pathname).toBe('/privacidad');
    expect(app.texto).toContain('Puedes ejercer tus derechos.');
    expect(app.texto).toContain('Versión 2026.2');
    expect(app.enviada('GET /textos/AVISO').autorizacion).toBeUndefined();
  });

  it('está enlazado en el perfil y, si no carga, se puede reintentar', async () => {
    const app = await App.abrir('/perfil', { 'GET /textos/AVISO': fallo(500) });
    await app.pulsar('Aviso de privacidad');
    await app.ver('El servidor respondió 500.');
    app.respuestas['GET /textos/AVISO'] = AVISO;
    await app.pulsar('Reintentar');
    await app.ver('Usamos tus datos');
  });
});

describe('mis derechos', () => {
  const PEDIR = 'POST /movil/pedidos';
  const pedido = (cambios: Record<string, unknown> = {}) => ({
    idPedido: 1,
    tipo: 'ACCESO',
    estado: 'RECIBIDO',
    fechaPedido: '2026-12-01',
    fechaLimite: '2026-12-16',
    ...cambios,
  });
  const abrir = (mas: Record<string, unknown> = {}) =>
    App.abrir('/derechos', { 'GET /movil/pedidos': [], 'GET /movil/solicitudes': [], ...mas });

  it('se llega desde el perfil y ofrece los seis derechos', async () => {
    const app = await App.abrir('/perfil', {
      'GET /movil/pedidos': [],
      'GET /movil/solicitudes': [],
    });
    await app.pulsar('Mis derechos');
    await app.ver('Todavía no has hecho pedidos.');
    const opciones = [...app.raiz.querySelectorAll<HTMLOptionElement>('select option')];
    expect(opciones.map((o) => o.value).filter(Boolean)).toEqual([
      'ACCESO',
      'RECTIFICACION',
      'ELIMINACION',
      'OPOSICION',
      'PORTABILIDAD',
      'IMPUGNACION',
    ]);
    await app.pulsar('Enviar pedido');
    await app.ver('Elige qué quieres pedir.');
  });

  it('exige el motivo donde hace falta, envía el pedido y lo muestra con su plazo', async () => {
    const app = await abrir({
      [PEDIR]: fallo(409, 'Ya tienes un pedido igual en trámite.', 'PEDIDO_ABIERTO'),
    });
    await app.llenar('¿Qué quieres pedir?', 'RECTIFICACION');
    await app.pulsar('Enviar pedido');
    await app.ver('Cuéntanos el motivo de tu pedido.');
    await app.llenar('Motivo', ' Mi casa ');
    await app.pulsar('Enviar pedido');
    await app.ver('Mínimo 10 caracteres.');
    expect(app.veces(PEDIR)).toBe(0);
    await app.llenar('Motivo', ' Mi dirección cambió ');
    await app.pulsar('Enviar pedido');
    await app.ver('Ya tienes un pedido igual en trámite.');
    app.respuestas[PEDIR] = pedido({ tipo: 'RECTIFICACION' });
    app.respuestas['GET /movil/pedidos'] = [pedido({ tipo: 'RECTIFICACION' })];
    await app.pulsar('Enviar pedido');
    await app.ver('Te responderemos hasta el 16 dic 2026');
    expect(app.enviada(PEDIR).cuerpo).toEqual({
      tipo: 'RECTIFICACION',
      motivo: 'Mi dirección cambió',
    });
  });

  it('el motivo es opcional para eliminar los datos', async () => {
    const app = await abrir({ [PEDIR]: pedido({ tipo: 'ELIMINACION' }) });
    await app.llenar('¿Qué quieres pedir?', 'ELIMINACION');
    await app.ver('no se pueden recuperar');
    await app.pulsar('Enviar pedido');
    await app.ver('Recibimos tu pedido.');
    expect(app.enviada(PEDIR).cuerpo).toEqual({ tipo: 'ELIMINACION' });
  });

  it('la revisión de una decisión se pide sobre una solicitud rechazada', async () => {
    const app = await abrir({
      'GET /movil/solicitudes': [
        {
          idSolicitud: 8,
          numero: 'SC-8',
          producto: 'Consumo',
          estado: 'RECHAZADA',
          impugnable: true,
        },
        { idSolicitud: 9, numero: 'SC-9', producto: 'Consumo', estado: 'RECHAZADA' },
      ],
      [PEDIR]: pedido({ tipo: 'IMPUGNACION', idSolicitud: 8 }),
    });
    await app.llenar('¿Qué quieres pedir?', 'IMPUGNACION');
    await app.ver('SC-8');
    expect(app.texto).not.toContain('SC-9');
    await app.llenar('Motivo', 'Cambió mi ingreso');
    await app.pulsar('Enviar pedido');
    await app.ver('Elige la solicitud que quieres que revisemos.');
    await app.llenar('Solicitud', 8);
    const consultas = app.veces('GET /movil/solicitudes');
    await app.pulsar('Enviar pedido');
    await app.ver('Recibimos tu pedido.');
    expect(app.veces('GET /movil/solicitudes')).toBe(consultas + 1); // la enviada ya no se ofrece
    expect(app.enviada(PEDIR).cuerpo).toEqual({
      tipo: 'IMPUGNACION',
      idSolicitud: 8,
      motivo: 'Cambió mi ingreso',
    });
  });

  it('no ofrece una solicitud que el servidor no admite revisar', async () => {
    const app = await abrir({
      'GET /movil/solicitudes': [
        { idSolicitud: 8, numero: 'SC-8', producto: 'Consumo', estado: 'RECHAZADA' },
      ],
    });
    await app.llenar('¿Qué quieres pedir?', 'IMPUGNACION');
    await app.ver('No tienes solicitudes rechazadas');
    expect(app.texto).not.toContain('SC-8');
  });

  it('sin solicitudes rechazadas lo explica y no deja enviar', async () => {
    const app = await abrir();
    await app.llenar('¿Qué quieres pedir?', 'IMPUGNACION');
    await app.ver('No tienes solicitudes rechazadas');
    expect(app.uno<HTMLButtonElement>('button[type=submit]').disabled).toBe(true);
  });

  it('muestra la respuesta de la cooperativa', async () => {
    const app = await abrir({
      'GET /movil/pedidos': [
        pedido({
          tipo: 'ELIMINACION',
          estado: 'RESUELTO',
          resultado: 'NEGADO',
          respuesta: 'Tienes un crédito vigente.',
          fechaRespuesta: '2026-12-05',
        }),
      ],
    });
    await app.ver('Negado el 5 dic 2026');
    expect(app.texto).toContain('Tienes un crédito vigente.');
    expect(app.texto).not.toContain('Te responderemos');
  });

  it('descarga una copia de sus datos', async () => {
    const crear = vi.fn((_: Blob) => 'blob:copia');
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: crear, revokeObjectURL: vi.fn() }));
    const nombres: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      nombres.push(this.download);
    });
    const app = await abrir({ 'GET /movil/datos': fallo(500) });
    const boton = [...app.raiz.querySelectorAll('button')].find((b) =>
      b.textContent?.includes('Descargar mis datos'),
    )!;
    boton.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await app.ver('El servidor respondió 500.');
    expect(crear).not.toHaveBeenCalled();
    app.respuestas['GET /movil/datos'] = { socio: { nombres: 'Luz' } };
    boton.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await vi.waitFor(() => expect(nombres).toEqual(['mis-datos-pjl.json']));
    expect(await crear.mock.calls[0][0].text()).toContain('"nombres": "Luz"');
  });
});

describe('contacto y usuario', () => {
  const PEDIR = 'POST /movil/contacto';
  const CONFIRMAR = 'POST /movil/contacto/confirmacion';

  it('cambia el correo con el código que llega al correo actual', async () => {
    const app = await App.abrir('/perfil', {
      'GET /movil/inicio': INICIO,
      [PEDIR]: { idCambio: 7, expira: '2026-12-31T10:15:00', enviadoA: 'l***@ejemplo.test' },
      [CONFIRMAR]: fallo(422, 'El código no es correcto.'),
    });
    await app.pulsar('Cambiar contacto o usuario');
    expect(location.pathname).toBe('/acceso');
    await app.ver('luz@ejemplo.test');
    await app.pulsar('Enviar código');
    await app.ver('Escribe tu correo o tu celular nuevo.');
    await app.llenar('Celular nuevo', '123');
    await app.pulsar('Enviar código');
    await app.ver('El celular tiene 10 dígitos y empieza con 09.');
    await app.llenar('Celular nuevo', '');
    await app.llenar('Correo nuevo', 'sin-arroba');
    await app.pulsar('Enviar código');
    await app.ver('Revisa el correo');
    expect(app.veces(PEDIR)).toBe(0);
    await app.llenar('Correo nuevo', 'nueva@ejemplo.test');
    await app.pulsar('Enviar código');
    await app.ver('l***@ejemplo.test');
    expect(app.enviada(PEDIR).cuerpo).toEqual({ correo: 'nueva@ejemplo.test' });

    await app.llenar('Código', '12');
    await app.pulsar('Guardar cambio');
    await app.ver('El código tiene 6 dígitos.');
    expect(app.veces(CONFIRMAR)).toBe(0);
    await app.llenar('Código', '123456');
    await app.pulsar('Guardar cambio');
    await app.ver('El código no es correcto.');
    app.respuestas[CONFIRMAR] = {};
    await app.pulsar('Guardar cambio');
    await app.ver('Tu contacto quedó actualizado.');
    expect(app.enviada(CONFIRMAR).cuerpo).toEqual({ idCambio: 7, codigo: '123456' });
  });

  it('sin correo registrado indica que se hace en la agencia', async () => {
    const app = await App.abrir('/acceso', {
      'GET /movil/inicio': { ...INICIO, socio: { ...INICIO.socio, correo: null } },
    });
    await app.ver('No tienes un correo registrado');
    expect(app.texto).not.toContain('Enviar código');
  });

  it('crea un usuario propio con la clave actual', async () => {
    const GUARDAR = 'PUT /movil/alias';
    const app = await App.abrir('/acceso', {
      'GET /movil/inicio': INICIO,
      'GET /auth/yo': { alias: null },
      [GUARDAR]: fallo(409, 'Ese usuario ya existe.', 'ALIAS_EN_USO'),
    });
    await app.ver('Ingresas con tu cédula');
    await app.llenar('Usuario nuevo', '12345');
    await app.llenar('Clave actual', 'Pjl.2026');
    await app.pulsar('Guardar usuario');
    await app.ver('De 4 a 40 caracteres: letras sin tilde');
    await app.ver('no solo números');
    expect(app.veces(GUARDAR)).toBe(0);
    await app.llenar('Usuario nuevo', 'luz.prueba');
    await app.pulsar('Guardar usuario');
    await app.ver('Ese usuario ya existe.');
    app.respuestas[GUARDAR] = { alias: 'luz.del.servidor' };
    app.respuestas['GET /auth/yo'] = { alias: 'luz.prueba' };
    await app.pulsar('Guardar usuario');
    await app.ver('Desde ahora ingresas con luz.del.servidor');
    await app.ver('Tu usuario es luz.prueba');
    expect(app.enviada(GUARDAR).cuerpo).toEqual({ alias: 'luz.prueba', claveActual: 'Pjl.2026' });
  });

  it('ingresa con el usuario propio', async () => {
    const app = await App.abrir(
      '/ingreso',
      {
        'POST /auth/login': { token: 't', expiraEn: 60, usuario: { nombre: 'Luz' } },
        'GET /movil/inicio': INICIO,
      },
      false,
    );
    await app.llenar('Cédula o usuario', ' luz.prueba ');
    await app.llenar('Clave', 'Demo.1');
    await app.pulsar('Ingresar');
    await app.ver('Hola, Luz');
    expect(app.enviada('POST /auth/login').cuerpo.usuario).toBe('luz.prueba');
  });
});

describe('segundo factor', () => {
  const bytes = (s: string) => new Uint8Array([...s].map((c) => c.charCodeAt(0))).buffer;
  const PAGO = 'POST /movil/creditos/5/pagos';
  const OPCIONES = 'POST /auth/biometria/transaccion/opciones';
  const EXIGE = fallo(403, 'Confirma con tu huella.', 'SEGUNDO_FACTOR_REQUERIDO');
  const RETO = {
    idReto: 'r-1',
    opciones: {
      challenge: 'YWJjZA',
      rpId: 'localhost',
      timeout: 60000,
      userVerification: 'required',
      allowCredentials: [{ id: 'YWJj', type: 'public-key' }],
    },
  };
  const ASERCION = {
    credentialId: 'YWJj',
    clientDataJSON: 'e30',
    authenticatorData: 'YXV0aA',
    signature: 'c2ln',
  };
  const sensor = (get: unknown) => {
    vi.stubGlobal('PublicKeyCredential', {
      isUserVerifyingPlatformAuthenticatorAvailable: () => Promise.resolve(true),
    });
    Object.defineProperty(navigator, 'credentials', { configurable: true, value: { get } });
  };
  const lee = () =>
    Promise.resolve({
      rawId: bytes('abc'),
      response: {
        clientDataJSON: bytes('{}'),
        authenticatorData: bytes('auth'),
        signature: bytes('sig'),
      },
    });
  /** El servidor acepta el pago solo con el segundo factor. */
  const exigente = (app: () => App, ruta: string, bien: unknown) => () =>
    app().enviada(ruta).cuerpo.segundoFactor ? bien : EXIGE;
  const credito = {
    idCredito: 5,
    numeroOperacion: 'OP-5',
    producto: 'Consumo',
    plazoMeses: 12,
    cuotasPagadas: 3,
    estado: 'VIGENTE',
    pagos: [],
    tabla: [{ idCuota: 5, numero: 5, estado: 'PENDIENTE', pendiente: 112 }],
  };
  const abrirPago = async (mas: Record<string, unknown>) => {
    let app!: App;
    app = await App.abrir('/creditos/5', {
      'GET /movil/inicio': INICIO,
      'GET /movil/creditos/5': credito,
      [PAGO]: exigente(() => app, PAGO, { monto: 112, referencia: 'APP-9' }),
      ...mas,
    });
    await app.pulsar('Pagar cuota');
    await app.pulsar('Pagar $112.00');
    return app;
  };

  it('el pago pide la huella, ligada a ese crédito y monto, y conserva la clave', async () => {
    sensor(vi.fn(lee));
    const app = await abrirPago({ [OPCIONES]: RETO });
    await app.ver('Comprobante APP-9');
    expect(app.enviada(OPCIONES).cuerpo).toEqual({
      operacion: 'PAGO',
      referencia: 5,
      monto: 112,
    });
    expect(app.enviada(PAGO).cuerpo).toEqual({
      monto: 112,
      segundoFactor: { idReto: 'r-1', asercion: ASERCION },
    });
    const claves = app.peticiones.filter((p) => p.clave === PAGO).map((p) => p.idempotencia);
    expect(claves).toHaveLength(2);
    expect(claves[0]).toBe(claves[1]);
  });

  it('si cancela la huella no se cobra ni queda un pago por confirmar', async () => {
    sensor(vi.fn(() => Promise.reject(new DOMException('x', 'NotAllowedError'))));
    const app = await abrirPago({ [OPCIONES]: RETO });
    await app.ver('No se completó la lectura de tu huella o rostro.');
    expect(app.texto).toContain('No hicimos ningún cobro.');
    expect(app.texto).not.toContain('No sabemos si tu último pago');
    expect(app.veces(PAGO)).toBe(1);
  });

  it.each([
    ['el servidor no tiene una', { ...RETO, opciones: { ...RETO.opciones, allowCredentials: [] } }],
    ['el servidor la exige', EXIGE],
  ])('sin huella activada explica cómo activarla (%s)', async (_, respuesta) => {
    sensor(vi.fn(lee));
    const app = await abrirPago({ [OPCIONES]: respuesta });
    await app.ver('Activa tu huella o rostro en Perfil');
    expect(app.uno<HTMLAnchorElement>('.hoja a[href="/perfil"]').textContent).toContain('Perfil');
    expect(app.veces(PAGO)).toBe(1);
  });

  it('en un dispositivo sin sensor propone otra forma de seguir', async () => {
    const app = await abrirPago({ [OPCIONES]: RETO });
    await app.ver('Este dispositivo no tiene huella o rostro');
    expect(app.veces(OPCIONES)).toBe(0);
  });

  it('la aceptación de la oferta pide la huella por el monto aprobado', async () => {
    sensor(vi.fn(lee));
    const ACEPTAR = 'POST /movil/solicitudes/9/aceptacion';
    let app!: App;
    app = await App.abrir('/solicitudes/9', {
      'GET /movil/solicitudes/9': {
        idSolicitud: 9,
        idEtapa: 5,
        idSubetapa: '5.1',
        estado: 'APROBADA',
        condicion: { montoAprobado: 800, plazoMeses: 10, cuotaMensual: 90, version: 1 },
        documentos: [],
        lineaTiempo: [],
      },
      [OPCIONES]: RETO,
      [ACEPTAR]: exigente(() => app, ACEPTAR, {}),
    });
    await app.pulsar('Revisar y aceptar');
    await app.pulsar('Acepto la oferta');
    await app.ver('Oferta aceptada.');
    expect(app.enviada(OPCIONES).cuerpo).toEqual({
      operacion: 'ACEPTACION',
      referencia: 9,
      monto: 800,
    });
    expect(app.enviada(ACEPTAR).cuerpo).toEqual({
      version: 1,
      segundoFactor: { idReto: 'r-1', asercion: ASERCION },
    });
  });
});

describe('límites del servidor', () => {
  it('un 429 sin detalle dice cuánto esperar', async () => {
    const app = await App.abrir('/derechos', {
      'GET /movil/solicitudes': [],
      'GET /movil/pedidos': fallo(429, undefined, undefined, { 'Retry-After': '90' }),
    });
    await app.ver('Hiciste demasiados intentos seguidos. Espera 2 minutos y vuelve a intentar.');
  });
});

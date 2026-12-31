import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App, cerrarApps, fallo } from './soporte';
import { firma, NUEVO, TEXTO } from './textos';

const SESION = 'pjl.movil.sesion';
const CEDULA = '1100000007'; // sintética: solo cumple el dígito verificador
const dentroDe = (dias: number) =>
  new Date(Date.now() + dias * 86_400_000).toISOString().slice(0, 10);

const CREDITO = {
  idCredito: 5,
  numeroOperacion: 'OP-5',
  producto: 'Microcrédito Minorista',
  monto: 1200,
  plazoMeses: 12,
  tasaNominal: 21.8,
  cuotaMensual: 112,
  saldoCapital: 900,
  diasMora: 0,
  estado: 'VIGENTE',
  cuotasPagadas: 3,
  proximoVencimiento: dentroDe(5),
  montoVencido: 0,
  fechaDesembolso: '2026-08-01',
};
const inicio = (cambios: Record<string, unknown> = {}) => ({
  socio: {
    nombres: 'Luz María',
    apellidos: 'Prueba',
    numeroSocio: '000123',
    agencia: 'Matriz',
    celular: '0990000000',
    correo: 'luz@ejemplo.test',
  },
  cuentas: [
    { numero: '2201000001', tipo: 'AHORRO_VISTA', nombre: 'Ahorro a la vista', saldo: 300 },
    { numero: '2201000002', tipo: 'PLAZO_FIJO', nombre: 'Plazo fijo', saldo: 1000 },
    { numero: '2201000003', tipo: 'AHORRO_PROGRAMADO', nombre: 'Programado', saldo: 50 },
  ],
  creditos: [],
  solicitudes: [],
  consentimiento: null,
  avisos: [{ id: 'a', tipo: 'SEGURIDAD', titulo: 'Nunca pedimos tu clave', texto: 'Cuídala.' }],
  ...cambios,
});
const PRODUCTOS = {
  meta: { nota: 'Tarifario de prueba' },
  productos: [
    {
      id: 7,
      nombre: 'Consumo',
      segmento: 'CONSUMO',
      subsegmento: 'Consumo',
      descripcion: 'Para tu hogar.',
      montoMinimo: 500,
      montoMaximo: 8000,
      plazoMaximoMeses: 48,
      tasaReferencial: 15,
      requisitos: ['Cédula'],
    },
    {
      id: 25,
      nombre: 'Nanocrédito',
      segmento: 'MICROCREDITO',
      subsegmento: 'Minorista',
      descripcion: 'Para tu negocio.',
      montoMinimo: 50,
      montoMaximo: 300,
      plazoMaximoMeses: 6,
      tasaReferencial: 22,
      requisitos: ['RUC o RISE'],
    },
  ],
};
const AUTORIZACION = {
  idConsentimiento: 3,
  versionTexto: '2026.1',
  fechaOtorgamiento: '2026-01-15',
  vigenteHasta: '2028-01-15',
  verificadoBiometria: false,
  metodoVerificacion: 'CREDENCIALES',
};
const SIMULACION = { cuota: 52.4, tasaNominal: 22, tasaEfectiva: 24.36, totalPagar: 314.4 };

beforeEach(() => sessionStorage.clear());
afterEach(async () => {
  await cerrarApps();
  vi.unstubAllGlobals();
});

describe('ingreso', () => {
  it('sin sesión lleva al ingreso, valida los datos y entra', async () => {
    let valida = false;
    const app = await App.abrir(
      '/',
      {
        'GET /auth/demo': { clave: 'Demo.1', socio: { usuario: CEDULA, nombre: 'Luz' } },
        'POST /auth/login': () =>
          valida
            ? { token: 'nuevo', expiraEn: 60, usuario: { nombre: 'Luz' } }
            : fallo(401, 'Cédula o clave incorrectas.'),
        'GET /movil/inicio': inicio(),
      },
      false,
    );
    await app.ver('Tu crédito, en tu teléfono');
    expect(location.pathname).toBe('/ingreso');
    await app.llenar('Cédula', '110');
    await app.pulsar('Ingresar');
    await app.ver('Escribe tu cédula de 10 dígitos o tu usuario.');
    await app.llenar('Cédula', CEDULA);
    await app.pulsar('Ingresar');
    await app.ver('Escribe tu clave.');
    expect(app.veces('POST /auth/login')).toBe(0);

    await app.pulsar('Datos de prueba');
    await app.pulsar('Mostrar clave');
    expect(app.uno<HTMLInputElement>('input[autocomplete=current-password]').type).toBe('text');
    await app.pulsar('Ingresar');
    await app.ver('Cédula o clave incorrectas.');
    expect(sessionStorage.getItem(SESION)).toBeNull();

    valida = true;
    await app.pulsar('Ingresar');
    await app.ver('Hola, Luz');
    expect(app.enviada('POST /auth/login').cuerpo).toEqual({
      usuario: CEDULA,
      clave: 'Demo.1',
      app: 'movil',
    });
    expect(app.enviada('GET /movil/inicio').autorizacion).toBe('Bearer nuevo');
  });

  it('el enlace del aviso de bloqueo quita el bloqueo una sola vez', async () => {
    const token = 'a'.repeat(43);
    let respuesta: unknown = fallo(0);
    const app = await App.abrir(
      `/desbloquear#token=${token}`,
      { 'POST /auth/recuperar/desbloquear': () => respuesta },
      false,
    );
    await app.ver('Desbloquea tu acceso');
    expect(location.hash).toBe('');
    expect(app.veces('POST /auth/recuperar/desbloquear')).toBe(0); // abrirlo no lo gasta
    await app.pulsar('Desbloquear');
    await app.ver('Sin conexión');
    respuesta = { desbloqueado: true };
    await app.pulsar('Desbloquear');
    await app.ver('Ya puedes ingresar con tu clave de siempre.');
    expect(document.activeElement?.textContent).toBe('Acceso desbloqueado');
    expect(app.enviada('POST /auth/recuperar/desbloquear').cuerpo).toEqual({ token });
  });

  it('un enlace de desbloqueo vencido o incompleto lo dice', async () => {
    const app = await App.abrir(
      `/desbloquear#token=${'b'.repeat(43)}`,
      { 'POST /auth/recuperar/desbloquear': fallo(410) },
      false,
    );
    await app.pulsar('Desbloquear');
    await app.ver('El enlace ya no sirve');
    const otra = await App.abrir('/desbloquear', {}, false);
    await otra.ver('El enlace ya no sirve');
  });

  it('un 401 borra la sesión del navegador', async () => {
    await App.abrir('/', { 'GET /movil/inicio': fallo(401) });
    await vi.waitFor(() => expect(sessionStorage.getItem(SESION)).toBeNull());
  });

  it.each([
    ['cerrar sesión', async (app: App) => app.pulsar('Cerrar sesión')],
    [
      'vencer la sesión',
      async (app: App) => {
        sessionStorage.removeItem(SESION);
        await app.pulsar('Inicio');
      },
    ],
  ])('tras %s, otro socio no ve los datos del anterior', async (_caso, terminar) => {
    let responder!: (datos: unknown) => void;
    const app = await App.abrir('/', {
      'GET /movil/inicio': inicio(),
      'GET /movil/consentimientos': [],
      'GET /info/agencias': { agencias: [] },
      'GET /auth/demo': fallo(404),
      'POST /auth/login': { token: 'de-rosa', expiraEn: 60, usuario: { nombre: 'Rosa' } },
    });
    await app.ver('Hola, Luz');
    await app.ver('$300.00');
    await app.pulsar('Perfil');
    await app.ver('No has firmado autorizaciones.'); // el perfil ya pidió sus datos con la sesión de Luz
    await terminar(app);
    await app.ver('Tu crédito, en tu teléfono');

    app.respuestas['GET /movil/inicio'] = () => new Promise((r) => (responder = r));
    await app.llenar('Cédula', '1100000015');
    await app.llenar('Clave', 'Otra.1');
    await app.pulsar('Ingresar');
    await vi.waitFor(() =>
      expect(app.enviada('GET /movil/inicio').autorizacion).toBe('Bearer de-rosa'),
    );
    // Mientras responde la red no queda nada de Luz en la pantalla
    expect(app.texto).not.toContain('Luz');
    expect(app.texto).not.toContain('$300.00');

    const { socio, cuentas } = inicio();
    responder(
      inicio({
        socio: { ...socio, nombres: 'Rosa Elena' },
        cuentas: [{ ...cuentas[0], saldo: 75 }],
      }),
    );
    await app.ver('Hola, Rosa');
    await app.ver('$75.00');
    // Al salir no se pide nada sin sesión: un 401 mostraría «Tu sesión terminó»
    expect(app.peticiones.filter((p) => p.clave.includes('/movil/') && !p.autorizacion)).toEqual(
      [],
    );
  });

  it('al salir no quedan datos en memoria, aunque no se vuelva a ingresar', async () => {
    const app = await App.abrir('/perfil', {
      'GET /movil/inicio': inicio(),
      'GET /movil/consentimientos': [],
      'GET /info/agencias': { agencias: [] },
      'GET /auth/demo': fallo(404),
      'GET /info/productos': PRODUCTOS,
      'POST /info/simulaciones': SIMULACION,
    });
    await app.ver('Luz María');
    await app.pulsar('Cerrar sesión');
    await app.ver('Tu crédito, en tu teléfono');
    app.respuestas['GET /movil/inicio'] = () => new Promise(() => undefined);
    // Otra sesión en la misma pestaña, sin pasar por el formulario
    sessionStorage.setItem(
      SESION,
      JSON.stringify({ token: 'de-rosa', usuario: {}, expira: Date.now() + 60_000 }),
    );
    await app.pulsar('Simula');
    await app.pulsar('Inicio');
    await vi.waitFor(() => expect(location.pathname).toBe('/'));
    await app.reposo();
    expect(app.texto).not.toContain('Luz');
    await vi.waitFor(() =>
      expect(app.enviada('GET /movil/inicio').autorizacion).toBe('Bearer de-rosa'),
    );
  });

  it('una sesión vencida o ilegible no cuenta como sesión', async () => {
    sessionStorage.setItem(SESION, '{mal');
    await App.abrir('/ingreso?vencida=1', {}, false);
    const { leerSesion } = await import('../api');
    expect(leerSesion()).toBeNull();
    sessionStorage.setItem(SESION, JSON.stringify({ token: 'x', expira: 1 }));
    expect(leerSesion()).toBeNull();
  });
});

describe('inicio', () => {
  it('sin créditos invita a solicitar y explica la autorización LOPDP', async () => {
    const app = await App.abrir('/', { 'GET /movil/inicio': inicio() });
    await app.ver('Solicita tu crédito');
    await app.ver('Todavía no tienes créditos activos.');
    await app.ver('No tienes una autorización vigente.');
    expect(app.texto).toContain('•••• 0001');
    expect(app.texto).not.toContain('2201000001'); // la cuenta completa no se muestra
  });

  it('avisa si no hay conexión y permite reintentar', async () => {
    const app = await App.abrir('/', { 'GET /movil/inicio': fallo(0) });
    await app.ver('Sin conexión. Revisa tu internet');
    app.respuestas['GET /movil/inicio'] = inicio();
    await app.pulsar('Reintentar');
    await app.ver('Hola, Luz');
    expect(app.texto).not.toContain('Sin conexión');
  });

  it('paga la próxima cuota desde la cuenta de ahorros', async () => {
    const app = await App.abrir('/', {
      'GET /movil/inicio': inicio({
        creditos: [
          { ...CREDITO, idCredito: 6, proximoVencimiento: dentroDe(40) },
          CREDITO,
          { ...CREDITO, idCredito: 8, proximoVencimiento: null },
        ],
        solicitudes: [
          {
            idSolicitud: 9,
            numero: 'SC-9',
            producto: 'Consumo',
            montoSolicitado: 900,
            montoAprobado: 800,
            idEtapa: 5,
            idSubetapa: '5.1',
            estado: 'APROBADA',
          },
        ],
        consentimiento: { vigenteHasta: '2028-01-15' },
      }),
      'GET /movil/creditos/5': {
        ...CREDITO,
        pagos: [],
        tabla: [
          { idCuota: 1, numero: 3, estado: 'PAGADA', pendiente: 0 },
          { idCuota: 2, numero: 4, estado: 'PENDIENTE', pendiente: 112.004 },
        ],
      },
      'POST /movil/creditos/5/pagos': fallo(422, 'La cuenta está bloqueada.'),
    });
    await app.ver('Revisa y acepta tu oferta');
    await app.ver('Próxima cuota');
    await app.pulsar('Pagar cuota');
    await app.ver('Pagar $112.00');
    await app.pulsar('Pagar $112.00');
    await app.ver('La cuenta está bloqueada.');
    app.respuestas['POST /movil/creditos/5/pagos'] = { monto: 112, referencia: 'CMP-1' };
    await app.pulsar('Pagar $112.00');
    await app.ver('Comprobante CMP-1');
    expect(app.enviada('POST /movil/creditos/5/pagos').cuerpo).toEqual({ monto: 112 });
    await app.pulsar('Listo');
    await vi.waitFor(() => expect(app.raiz.querySelector('.hoja-capa.abierta')).toBeNull());
  });
});

describe('crédito', () => {
  const detalle = (cambios: Record<string, unknown> = {}) => ({
    ...CREDITO,
    pagos: [
      { idPago: 1, monto: 112, canal: 'MOVIL', fechaPago: '2026-11-01T10:00:00' },
      { idPago: 2, monto: 112, canal: 'VENTANILLA', fechaPago: '2026-10-01T10:00:00' },
      { idPago: 3, monto: 112, canal: 'DEBITO_AUTOMATICO', fechaPago: '2026-09-01T10:00:00' },
    ],
    tabla: [
      { idCuota: 1, numero: 1, estado: 'PAGADA' },
      { idCuota: 2, numero: 2, estado: 'VENCIDA', pendiente: 200, diasAtraso: 35 },
      { idCuota: 3, numero: 3, estado: 'VENCIDA', pendiente: 150, diasAtraso: 5 },
      { idCuota: 4, numero: 4, estado: 'PARCIAL', pendiente: 10 },
      { idCuota: 5, numero: 5, estado: 'PENDIENTE', pendiente: 112 },
    ],
    ...cambios,
  });

  it('suma las cuotas vencidas y no deja pagar sin saldo', async () => {
    const app = await App.abrir('/creditos/5', {
      'GET /movil/inicio': inicio(),
      'GET /movil/creditos/5': detalle(),
    });
    await app.ver('Vencida 35 d');
    expect(app.texto).toContain('Débito automático');
    await app.pulsar('Pagar cuota');
    await app.ver('2 cuotas vencidas');
    await app.ver('Tu saldo no alcanza.');
    const pagar = [...app.raiz.querySelectorAll('button')].find(
      (b) => b.textContent === 'Pagar $350.00',
    );
    expect(pagar?.disabled).toBe(true);
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await vi.waitFor(() => expect(app.raiz.querySelector('.hoja-capa.abierta')).toBeNull());
  });

  it('un pago sin respuesta se confirma con la misma clave y monto, aunque se recargue la app', async () => {
    const PAGO = 'POST /movil/creditos/5/pagos';
    const cuota = { idCuota: 5, numero: 5, estado: 'PENDIENTE', pendiente: 112 };
    const red = (pago: unknown, pendiente = 112, saldo = 300) => ({
      'GET /movil/inicio': inicio({
        cuentas: [{ numero: '2201000001', tipo: 'AHORRO_VISTA', nombre: 'Ahorro', saldo }],
      }),
      'GET /movil/creditos/5': detalle({ tabla: [{ ...cuota, pendiente }] }),
      [PAGO]: pago,
    });
    const app = await App.abrir('/creditos/5', red(fallo(0)));
    await app.pulsar('Pagar cuota');
    await app.pulsar('Pagar $112.00');
    await app.ver('Sin conexión.');
    await app.ver('No sabemos si tu último pago se completó.');
    const { idempotencia } = app.enviada(PAGO);
    expect(idempotencia).toMatch(/^[0-9a-f-]{36}$/);
    app.respuestas[PAGO] = fallo(502, 'No se pudo contactar al core.');
    await app.pulsar('Confirmar pago de $112.00');
    await app.ver('No se pudo contactar al core.');
    expect(app.enviada(PAGO).idempotencia).toBe(idempotencia);

    // Al recargar, el core ya cobró: el saldo bajó y la cuota sugerida es otra, pero se confirma el mismo pago
    const otra = await App.abrir('/creditos/5', red({ monto: 112, referencia: 'APP-1' }, 90, 38));
    await otra.pulsar('Pagar cuota');
    await otra.pulsar('Confirmar pago de $112.00');
    await otra.ver('Comprobante APP-1');
    expect(otra.enviada(PAGO)).toMatchObject({ idempotencia, cuerpo: { monto: 112 } });

    // Confirmado, el siguiente pago lleva su propia clave; un rechazo (422) también la libera
    const nueva = await App.abrir('/creditos/5', red(fallo(422, 'La cuenta está bloqueada.'), 90));
    await nueva.pulsar('Pagar cuota');
    await nueva.pulsar('Pagar $90.00');
    await nueva.ver('La cuenta está bloqueada.');
    const rechazada = nueva.enviada(PAGO).idempotencia;
    expect(rechazada).not.toBe(idempotencia);
    await nueva.pulsar('Pagar $90.00');
    expect(nueva.veces(PAGO)).toBe(2);
    expect(nueva.enviada(PAGO).idempotencia).not.toBe(rechazada);
  });

  it('un cobro por confirmar en el servidor se repite por su monto, aunque la app no tenga la clave', async () => {
    const PAGO = 'POST /movil/creditos/5/pagos';
    const cuota = { idCuota: 5, numero: 5, estado: 'PENDIENTE', pendiente: 90 };
    const abierto = { monto: 112, estado: 'POR_CONFIRMAR' };
    const con = (pagoPorConfirmar: unknown) => detalle({ tabla: [cuota], pagoPorConfirmar });
    const app = await App.abrir('/creditos/5', {
      'GET /movil/inicio': inicio(),
      'GET /movil/creditos/5': con(null),
      [PAGO]: fallo(409, 'Tienes un pago de $112.00 por confirmar.', 'PAGO_POR_CONFIRMAR'),
    });
    await app.pulsar('Pagar cuota');
    await app.ver('Pagar $90.00');
    app.respuestas['GET /movil/creditos/5'] = con(abierto); // otra pestaña pagó mientras tanto
    await app.pulsar('Pagar $90.00');
    await app.ver('Confirmar pago de $112.00');

    // Cobrado y sin registrar: sigue pendiente. No se guarda como pago propio
    app.respuestas[PAGO] = fallo(409, 'Falta registrar tu pago.', 'PENDIENTE_REGISTRO');
    await app.pulsar('Confirmar pago de $112.00');
    await app.ver('Falta registrar tu pago.');
    expect(app.enviada(PAGO).cuerpo).toEqual({ monto: 112, soloConfirmar: true });
    await app.ver('Confirmar pago de $112.00');

    // Se resolvió por otro lado: la app vuelve a la cuota y no repite el cobro
    app.respuestas['GET /movil/creditos/5'] = con(null);
    app.respuestas[PAGO] = fallo(409, 'Ese pago ya no está por confirmar.', 'PAGO_RESUELTO');
    await app.pulsar('Confirmar pago de $112.00');
    await app.ver('Pagar $90.00');
    app.respuestas[PAGO] = { monto: 90, referencia: 'APP-2' };
    await app.pulsar('Pagar $90.00');
    await app.ver('Comprobante APP-2');
    expect(app.enviada(PAGO).cuerpo).toEqual({ monto: 90 });
  });

  it('un pago propio cobrado y sin registrar conserva su clave', async () => {
    const PAGO = 'POST /movil/creditos/5/pagos';
    const cuota = { idCuota: 5, numero: 5, estado: 'PENDIENTE', pendiente: 90 };
    const app = await App.abrir('/creditos/5', {
      'GET /movil/inicio': inicio(),
      'GET /movil/creditos/5': detalle({ tabla: [cuota] }),
      [PAGO]: fallo(409, 'Falta registrar tu pago.', 'PENDIENTE_REGISTRO'),
    });
    await app.pulsar('Pagar cuota');
    await app.pulsar('Pagar $90.00');
    await app.ver('Falta registrar tu pago.');
    const { idempotencia } = app.enviada(PAGO);
    app.respuestas[PAGO] = { monto: 90, referencia: 'APP-3' };
    await app.pulsar('Confirmar pago de $90.00');
    await app.ver('Comprobante APP-3');
    expect(app.enviada(PAGO).idempotencia).toBe(idempotencia);
  });

  it('un crédito cancelado no se paga; uno ajeno muestra el error', async () => {
    const app = await App.abrir('/creditos/5', {
      'GET /movil/inicio': inicio(),
      'GET /movil/creditos/5': detalle({ estado: 'CANCELADO', pagos: [], tabla: [] }),
    });
    await app.ver('Crédito cancelado.');
    expect(app.raiz.querySelector('.cab-credito button')).toBeNull(); // sin botón de pago
    const otro = await App.abrir('/creditos/6', {
      'GET /movil/creditos/6': fallo(403, 'El crédito no es tuyo.'),
    });
    await otro.ver('El crédito no es tuyo.');
  });
});

describe('simulador', () => {
  it('es público, respeta los límites del producto y muestra el error del servidor', async () => {
    const app = await App.abrir(
      '/simulador',
      { 'GET /info/productos': PRODUCTOS, 'POST /info/simulacion': SIMULACION },
      false,
    );
    await app.ver('Ingresa para solicitarlo');
    await app.ver('$52.40');
    await app.llenar('Producto', 25);
    await vi.waitFor(() =>
      expect(app.enviada('POST /info/simulacion').cuerpo).toEqual({
        idProducto: 25,
        monto: 300,
        plazoMeses: 6,
      }),
    );
    expect(app.texto).toContain('RUC o RISE');
    app.respuestas['POST /info/simulacion'] = fallo(422, 'Monto fuera del tarifario.');
    await app.llenar('Monto', 9999);
    await app.ver('Monto fuera del tarifario.');
    await app.escribir(app.uno('input[aria-label="Ajustar monto"]'), 100);
    await app.escribir(app.uno('input[aria-label="Plazo en meses"]'), 3);
    await vi.waitFor(() =>
      expect(app.enviada('POST /info/simulacion').cuerpo).toMatchObject({
        monto: 100,
        plazoMeses: 3,
      }),
    );
  });

  it('avisa si el tarifario no responde', async () => {
    const app = await App.abrir('/simulador', { 'GET /info/productos': fallo(500) });
    await app.ver('El servidor respondió 500.');
    expect(app.veces('POST /info/simulacion')).toBe(0); // sin tarifario no se simula nada
  });
});

describe('solicitar', () => {
  it('pide cada dato, exige la autorización y envía la solicitud', async () => {
    const app = await App.abrir('/solicitar', {
      'GET /info/productos': PRODUCTOS,
      'POST /info/simulacion': SIMULACION,
      'GET /textos/AUTORIZACION': TEXTO,
      'POST /movil/solicitudes': fallo(409, 'Ya tienes una solicitud en curso.'),
    });
    await app.ver('¿Qué tipo de crédito necesitas?');
    await app.pulsar('Continuar');
    await app.ver('Elige el tipo de crédito.');
    expect(app.uno('.pie-flujo [role=alert]').textContent).toBe('Elige el tipo de crédito.'); // junto al botón
    await app.pulsar('Para mí o mi hogar');
    await app.ver('Consumo');
    await app.pulsar('Para mi negocio');
    await app.pulsar('Nanocrédito');
    await app.pulsar('Continuar');

    await app.llenar('Monto', 9999);
    await app.pulsar('Continuar');
    await app.ver('El monto va de $50.00 a $300.00.');
    await app.escribir(app.uno('input[aria-label="Ajustar monto"]'), 250);
    await app.escribir(app.uno('input[aria-label="Plazo en meses"]'), 6);
    await app.pulsar('Continuar');
    await app.ver('Cuéntanos para qué usarás el dinero.');
    await app.llenar('¿Para qué usarás', 'Mercadería');
    await app.ver('Cuota mensual referencial');
    await app.pulsar('Continuar');

    await app.pulsar('Continuar');
    await app.ver('Ingresa tu ingreso mensual.');
    await app.pulsar('Jubilado');
    await app.llenar('Sueldo o pensión', 600);
    await app.pulsar('Comerciante');
    await app.pulsar('Continuar');
    await app.ver('¿Cuántos meses llevas');
    await app.pulsar('Atrás');
    expect(app.texto).not.toContain('¿Cuántos meses llevas'); // el aviso es del paso que se dejó
    await app.pulsar('Continuar');
    await app.llenar('Meses en esta actividad', 24);
    await app.llenar('Nombre del negocio', 'Tienda');
    await app.llenar('Ingreso de tu cónyuge', 100);
    await app.llenar('Ahorros en bancos', 50);
    await app.llenar('Alimentación', 200);
    await app.ver('$500.00'); // 700 de ingresos − 200 de gastos
    await app.ver('7 % de tus ingresos');
    await app.pulsar('Continuar');

    await app.pulsar('Atrás');
    await app.pulsar('Continuar');
    await app.pulsar('Firmar y enviar');
    await app.ver('necesitamos tu autorización');
    expect(app.veces('POST /movil/solicitudes')).toBe(0); // sin autorización no se envía nada
    await app.pulsar('Leí y autorizo');
    await app.pulsar('Firmar y enviar');
    await app.ver('declara el origen lícito de tus fondos');
    expect(app.veces('POST /movil/solicitudes')).toBe(0); // la app no declara por el socio
    await app.pulsar('Declaro bajo juramento');
    await app.pulsar('Firmar y enviar');
    await app.ver('Ya tienes una solicitud en curso.');
    await app.pulsar('Atrás');
    expect(app.texto).not.toContain('Ya tienes una solicitud en curso.');
    await app.pulsar('Continuar');

    app.respuestas['POST /movil/solicitudes'] = { idSolicitud: 9, numero: 'SC-9' };
    await app.pulsar('Firmar y enviar');
    await app.ver('Solicitud SC-9 creada.');
    expect(location.pathname).toBe('/solicitudes/9');
    expect(app.enviada('POST /movil/solicitudes').cuerpo).toEqual({
      idProducto: 25,
      monto: 250,
      plazoMeses: 6,
      destino: 'Mercadería',
      esPep: false,
      declaraLicitud: true,
      actividad: {
        condicion: 'COMERCIANTE',
        empresa: 'Tienda',
        tiempoTrabajoMeses: 24,
        sector: 'COMERCIO',
      },
      ingresos: { principal: 600, conyuge: 100 },
      egresos: { alimentacion: 200 },
      ahorros: 50,
      autorizacion: { ...firma(), actividadEconomica: 'Comerciante' },
    });
  });

  /** Llena los tres primeros pasos y llega al de la autorización. */
  const hastaAutorizacion = async (respuestaInicio: unknown, texto: unknown = TEXTO) => {
    const app = await App.abrir('/solicitar', {
      'GET /movil/inicio': respuestaInicio,
      'GET /info/productos': PRODUCTOS,
      'POST /info/simulacion': SIMULACION,
      'GET /textos/AUTORIZACION': texto,
      'POST /movil/solicitudes': { idSolicitud: 9, numero: 'SC-9' },
      'GET /movil/solicitudes/9': fallo(404),
    });
    await app.pulsar('Nanocrédito');
    await app.pulsar('Continuar');
    await app.llenar('Monto', 250);
    await app.escribir(app.uno('input[aria-label="Plazo en meses"]'), 6);
    await app.llenar('¿Para qué usarás', 'Mercadería');
    await app.pulsar('Continuar');
    await app.llenar('Meses en esta actividad', 24);
    await app.llenar('Ganancia o ventas', 600);
    await app.pulsar('Continuar');
    await app.ver('Declaro bajo juramento');
    return app;
  };

  it('con una autorización vigente la muestra y no vuelve a pedir la firma', async () => {
    const app = await hastaAutorizacion(inicio({ consentimiento: AUTORIZACION }));
    await app.ver('No necesitas firmar de nuevo');
    expect(app.texto).toContain('2026.1');
    expect(app.texto).toContain('15 ene 2028');
    expect(app.texto).toContain('verificada con tus credenciales');
    expect(app.texto).not.toContain('Leí y autorizo');

    await app.pulsar('Declaro bajo juramento');
    await app.pulsar('Enviar solicitud');
    await app.ver('Solicitud SC-9 creada.');
    expect(app.enviada('POST /movil/solicitudes').cuerpo).not.toHaveProperty('autorizacion');
  });

  it('si la autorización se revocó mientras tanto, vuelve a pedir la firma', async () => {
    const app = await hastaAutorizacion(inicio({ consentimiento: AUTORIZACION }));
    app.respuestas['POST /movil/solicitudes'] = fallo(
      403,
      'El socio no tiene una autorización LOPDP vigente.',
      'SIN_CONSENTIMIENTO_LOPDP',
    );
    app.respuestas['GET /movil/inicio'] = inicio();
    await app.pulsar('Declaro bajo juramento');
    await app.pulsar('Enviar solicitud');
    await app.ver('Tu autorización ya no está vigente.');
    await app.ver('Leí y autorizo');

    app.respuestas['POST /movil/solicitudes'] = { idSolicitud: 9, numero: 'SC-9' };
    await app.pulsar('Leí y autorizo');
    await app.pulsar('Firmar y enviar');
    await app.ver('Solicitud SC-9 creada.');
    expect(app.enviada('POST /movil/solicitudes').cuerpo.autorizacion.acepta).toBe(true);
  });

  it('muestra el texto del servidor y firma esa versión', async () => {
    const app = await hastaAutorizacion(inicio());
    await app.ver('Autorizo la consulta de prueba.');
    expect(app.texto).toContain('Segundo párrafo de prueba.');
    expect(app.texto).toContain('Versión 2026.2');
    expect(app.uno<HTMLAnchorElement>('a[href="/privacidad"]').textContent).toContain(
      'Aviso de privacidad',
    );
  });

  it('sin el texto del servidor no se puede firmar', async () => {
    const app = await hastaAutorizacion(inicio(), fallo(500));
    await app.ver('No pudimos cargar el texto de la autorización.');
    expect(app.texto).not.toContain('Leí y autorizo');
    expect(app.uno<HTMLButtonElement>('button[type=submit]').disabled).toBe(true);
    app.respuestas['GET /textos/AUTORIZACION'] = TEXTO;
    await app.pulsar('Reintentar');
    await app.ver('Leí y autorizo');
    expect(app.uno<HTMLButtonElement>('button[type=submit]').disabled).toBe(false);
  });

  it('si el texto cambió, muestra el nuevo y pide leerlo y firmar otra vez', async () => {
    const app = await hastaAutorizacion(inicio());
    app.respuestas['POST /movil/solicitudes'] = fallo(
      409,
      'El texto cambió.',
      'TEXTO_DESACTUALIZADO',
    );
    await app.pulsar('Leí y autorizo');
    await app.pulsar('Declaro bajo juramento');
    app.respuestas['GET /textos/AUTORIZACION'] = NUEVO;
    await app.pulsar('Firmar y enviar');
    await app.ver('Texto más reciente.');
    await app.ver('El texto de la autorización cambió. Léelo y firma de nuevo.');
    await app.pulsar('Firmar y enviar');
    await app.ver('necesitamos tu autorización'); // la firma anterior no vale para el texto nuevo
    expect(app.veces('POST /movil/solicitudes')).toBe(1);
    app.respuestas['POST /movil/solicitudes'] = { idSolicitud: 9, numero: 'SC-9' };
    await app.pulsar('Leí y autorizo');
    await app.pulsar('Firmar y enviar');
    await app.ver('Solicitud SC-9 creada.');
    expect(app.enviada('POST /movil/solicitudes').cuerpo.autorizacion).toMatchObject(firma(NUEVO));
  });

  it('si no se puede consultar la autorización, pide la firma', async () => {
    const app = await hastaAutorizacion(fallo(500));
    await app.ver('Leí y autorizo');
  });
});

describe('seguimiento de la solicitud', () => {
  const solicitud = (cambios: Record<string, unknown> = {}) => ({
    idSolicitud: 9,
    numero: 'SC-9',
    producto: 'Consumo',
    montoSolicitado: 900,
    plazoMeses: 12,
    idEtapa: 1,
    idSubetapa: '1.1',
    estado: 'EN_PROCESO',
    dictamen: null,
    condicion: null,
    documentos: [],
    lineaTiempo: [
      { idHistorial: 1, evento: 'Solicitud creada', detalle: 'App', fecha: '2026-12-01' },
    ],
    ...cambios,
  });
  const CONDICION = {
    montoAprobado: 800,
    plazoMeses: 10,
    cuotaMensual: 90,
    tasaNominal: 15,
    version: 1,
  };
  const abrir = (cambios: Record<string, unknown>, mas: Record<string, unknown> = {}) =>
    App.abrir('/solicitudes/9', { 'GET /movil/solicitudes/9': solicitud(cambios), ...mas });

  it.each([
    [{ estado: 'RECHAZADA' }, 'Tu solicitud no fue aprobada'],
    [{ estado: 'BLOQUEADA' }, 'Tu solicitud está en revisión'],
    [{ estado: 'ACREDITANDO', idSubetapa: '5.2' }, 'Estamos acreditando tu crédito'],
    [{ estado: 'DESEMBOLSADA' }, '¡Tu crédito ya está en tu cuenta!'],
    [{ estado: 'DESISTIDA' }, 'Solicitud cerrada'],
    [{ estado: 'EN_COMITE' }, 'En revisión del comité'],
    [{ dictamen: 'SUJETO_VERIFICACION' }, 'En revisión del comité'],
    [{ estado: 'APROBADA' }, '¡Tu solicitud fue preaprobada!'],
    [{ estado: 'APROBADA', condicion: { aceptadaSocio: true } }, 'Firma en tu agencia'],
    [
      { estado: 'APROBADA', condicion: { aceptadaSocio: true, contratoFirmado: true } },
      'Listo para el desembolso',
    ],
  ])('explica al socio qué sigue: %o', async (cambios, texto) => {
    const app = await abrir(cambios);
    await app.ver(texto);
    expect(app.texto).not.toContain('PLA/FT'); // el motivo de un bloqueo no se le comparte
  });

  it('una solicitud bloqueada no se muestra como cerrada ni como no aprobada', async () => {
    const app = await abrir({ estado: 'BLOQUEADA' });
    await app.ver('Tu solicitud está en revisión');
    expect(app.uno('.arco').textContent).toContain('En revisión');
    expect(app.texto).not.toMatch(/Cerrada|No aprobada/);
  });

  it('una solicitud suspendida explica la pausa y se retoma al firmar de nuevo', async () => {
    const FIRMAR = 'POST /movil/consentimientos';
    const app = await abrir(
      { estado: 'SUSPENDIDA', idEtapa: 4, idSubetapa: '4.2' },
      { 'GET /textos/AUTORIZACION': TEXTO, [FIRMAR]: fallo(500) },
    );
    await app.ver('Tu solicitud está en pausa');
    expect(app.uno('.arco').textContent).toContain('En pausa');
    expect(app.texto).not.toMatch(/rechazada|No aprobada|Cerrada/i);
    await app.ver('Autorizo la consulta de prueba.');
    await app.pulsar('Firmar de nuevo');
    await app.ver('Marca que leíste y autorizas');
    expect(app.veces(FIRMAR)).toBe(0);
    await app.pulsar('Leí y autorizo');
    await app.pulsar('Firmar de nuevo');
    await app.ver('El servidor respondió 500.');
    app.respuestas[FIRMAR] = {};
    app.respuestas['GET /movil/solicitudes/9'] = solicitud({ estado: 'EN_COMITE' });
    await app.pulsar('Firmar de nuevo');
    await app.ver('En revisión del comité');
    expect(app.enviada(FIRMAR).cuerpo).toEqual(firma());
  });

  it('un rechazo que no admite revisión no la ofrece', async () => {
    const app = await abrir({
      estado: 'RECHAZADA',
      impugnacion: { disponible: false, pedido: null },
    });
    await app.ver('Tu solicitud no fue aprobada');
    expect(app.texto).not.toContain('Pedir revisión');
  });

  it('un rechazo informa el derecho a la revisión y permite pedirla', async () => {
    const PEDIR = 'POST /movil/pedidos';
    const pedido = {
      idPedido: 1,
      tipo: 'IMPUGNACION',
      idSolicitud: 9,
      estado: 'RECIBIDO',
      fechaPedido: '2026-12-01',
      fechaLimite: '2026-12-16',
    };
    const app = await abrir(
      { estado: 'RECHAZADA', impugnacion: { disponible: true, pedido: null } },
      { [PEDIR]: fallo(500) },
    );
    await app.ver('Tienes derecho a que una persona revise esta decisión');
    await app.pulsar('Pedir revisión');
    await app.pulsar('Enviar pedido');
    await app.ver('Cuéntanos por qué no estás de acuerdo.');
    expect(app.veces(PEDIR)).toBe(0);
    await app.llenar('no estás de acuerdo', ' Mis ingresos cambiaron. ');
    await app.pulsar('Enviar pedido');
    await app.ver('El servidor respondió 500.');
    await app.llenar('no estás de acuerdo', 'corto');
    await app.pulsar('Enviar pedido');
    await app.ver('Mínimo 10 caracteres.');
    expect(app.texto).not.toContain('El servidor respondió 500.');
    await app.llenar('no estás de acuerdo', ' Mis ingresos cambiaron. ');
    app.respuestas[PEDIR] = pedido;
    app.respuestas['GET /movil/solicitudes/9'] = solicitud({
      estado: 'RECHAZADA',
      impugnacion: { disponible: false, pedido },
    });
    await app.pulsar('Enviar pedido');
    await app.ver('Te responderemos hasta el 16 dic 2026');
    await vi.waitFor(() => expect(app.veces('GET /movil/solicitudes/9')).toBe(2));
    expect(app.veces('GET /movil/pedidos')).toBe(0);
    expect(app.texto).not.toContain('Pedir revisión');
    expect(app.enviada(PEDIR).cuerpo).toEqual({
      tipo: 'IMPUGNACION',
      idSolicitud: 9,
      motivo: 'Mis ingresos cambiaron.',
    });
  });

  it('verifica la identidad y avisa si no se pudo', async () => {
    const app = await abrir({}, { 'POST /movil/solicitudes/9/kyc': { resultado: 'RECHAZADO' } });
    await app.ver('Verifica tu identidad');
    const verificar = () =>
      [...app.raiz.querySelectorAll('button')].find((b) =>
        b.textContent?.includes('Verificar mis datos'),
      );
    expect(verificar()?.disabled).toBe(true); // falta el código dactilar
    await app.escribir(app.uno('input[placeholder="Ej. V1234E5678"]'), 'v1234e5678');
    await app.pulsar('Verificar mis datos');
    expect(app.enviada('POST /movil/solicitudes/9/kyc').cuerpo).toEqual({
      codigoDactilar: 'V1234E5678',
    });
    await app.ver('Acércate a tu agencia.');
    app.respuestas['POST /movil/solicitudes/9/kyc'] = { resultado: 'APROBADO' };
    await app.pulsar('Verificar mis datos');
    await app.ver('Identidad verificada.');
    app.respuestas['POST /movil/solicitudes/9/kyc'] = fallo(422, 'No se puede continuar.');
    app.respuestas['GET /movil/solicitudes/9'] = solicitud({ estado: 'BLOQUEADA' });
    await app.pulsar('Verificar mis datos');
    await app.ver('Tu solicitud está en revisión');
    expect(app.texto).not.toContain('Verificar mis datos'); // bloqueada: no puede reintentar
  });

  it('distingue los botones de carga por el nombre de cada documento pendiente', async () => {
    const app = await abrir({ idSubetapa: '1.3', documentos: [] });
    await app.ver('Sube tus documentos');
    const nombres = [...app.raiz.querySelectorAll('.docs li button')].map((boton) =>
      boton.getAttribute('aria-label'),
    );
    expect(nombres).toContain('Subir Foto de tu cédula (ambos lados)');
    expect(nombres).toContain('Subir Planilla de luz o agua');
    expect(nombres).toContain('Subir RUC o RISE, o tu rol de pagos');
  });

  it('sube los documentos y solo entonces permite enviar a evaluación', async () => {
    const app = await abrir(
      { idSubetapa: '1.3', documentos: [{ tipo: 'CEDULA' }, { tipo: 'ROL_PAGOS' }] },
      {
        'POST /movil/solicitudes/9/documentos': fallo(422, 'El archivo supera 10 MB.'),
        'POST /movil/solicitudes/9/envio': { resultado: null },
      },
    );
    await app.ver('Sube tus documentos');
    const enviar = () =>
      [...app.raiz.querySelectorAll('button')].find((b) => b.textContent?.includes('Enviar a'));
    expect(enviar()?.disabled).toBe(true);
    const campo = app.uno<HTMLInputElement>('input[type=file][accept="application/pdf"]');
    const abrirSelector = vi.spyOn(campo, 'click').mockImplementation(() => undefined);

    const subir = async () => {
      await app.pulsar('Subir Planilla');
      await app.pulsar('Elegir un PDF');
      const archivo = new File(['x'], 'luz.pdf', { type: 'application/pdf' });
      Object.defineProperty(campo, 'files', { value: [archivo], configurable: true });
      campo.dispatchEvent(new Event('change', { bubbles: true }));
      await app.reposo();
    };
    await subir();
    expect(abrirSelector).toHaveBeenCalledOnce();
    await app.ver('El archivo supera 10 MB.');
    const reintentar = app.uno<HTMLButtonElement>('.docs li:not(.ok) button');
    expect(reintentar.disabled).toBe(false);
    expect(reintentar.getAttribute('aria-label')).toBe('Subir Planilla de luz o agua');
    await vi.waitFor(() => expect(document.activeElement).toBe(reintentar)); // listo para reintentar
    app.respuestas['POST /movil/solicitudes/9/documentos'] = {};
    app.respuestas['GET /movil/solicitudes/9'] = solicitud({
      idSubetapa: '1.3',
      documentos: ['CEDULA', 'PLANILLA_SERVICIO', 'RUC_RISE'].map((tipo) => ({ tipo })),
    });
    await subir();
    await app.ver('Documento guardado.');
    // El foco pasa a la fila, que ya no tiene botón, y su texto dice el estado sin depender del color ni del icono
    await vi.waitFor(() =>
      expect(document.activeElement?.textContent).toBe('Planilla de luz o aguaDocumento recibido'),
    );
    const datos = app.enviada('POST /movil/solicitudes/9/documentos').cuerpo as FormData;
    expect(datos.get('tipo')).toBe('PLANILLA_SERVICIO');
    await vi.waitFor(() => expect(enviar()?.disabled).toBe(false));
    await app.pulsar('Enviar a evaluación');
    await app.ver('La evaluación termina en unos minutos.');
  });

  it('un documento rechazado se pide de nuevo y no deja enviar', async () => {
    const app = await abrir({
      idSubetapa: '1.3',
      documentos: [
        { tipo: 'CEDULA', estado: 'RECHAZADO' },
        { tipo: 'PLANILLA_SERVICIO', estado: 'VALIDADO' },
        { tipo: 'ROL_PAGOS', estado: 'RECIBIDO' },
      ],
    });
    await app.ver('Sube tus documentos');
    const filas = [...app.raiz.querySelectorAll('.docs li')];
    expect(filas[0].textContent).toContain('Súbelo de nuevo');
    expect(filas[0].querySelector('button')).not.toBeNull();
    expect(filas[1].textContent).toContain('Documento recibido');
    expect(filas[2].textContent).toContain('Documento recibido');
    const enviar = [...app.raiz.querySelectorAll('button')].find((b) =>
      b.textContent?.includes('Enviar a evaluación'),
    );
    expect(enviar?.disabled).toBe(true);
  });

  it('solo «Tomar una foto» usa la cámara y, si se cancela, se puede elegir otra opción', async () => {
    const app = await abrir({ idSubetapa: '1.3', documentos: [{ tipo: 'CEDULA' }] });
    await app.ver('Sube tus documentos');
    const filas = [...app.raiz.querySelectorAll('.docs li')].map((li) => li.textContent);
    expect(filas[0]).toContain('Documento recibido');
    expect(filas[1]).not.toContain('Documento recibido');

    await app.pulsar('Subir RUC');
    const hoja = app.uno('[role=dialog]:not([inert])');
    expect(hoja.getAttribute('aria-label')).toBe('Subir RUC o RISE, o tu rol de pagos');
    expect(hoja.closest('.contenido-inicio')).toBeNull(); // ahí el menú inferior taparía la última opción
    const [camara, galeria, pdf] = [
      ...hoja.querySelectorAll<HTMLInputElement>('input[type=file]'),
    ].map((e) => ({ usaCamara: e.hasAttribute('capture'), acepta: e.accept }));
    expect(camara.usaCamara).toBe(true);
    expect(galeria).toEqual({ usaCamara: false, acepta: 'image/jpeg,image/png,image/webp' });
    // Va solo: si el campo aceptara también imágenes, Android podría pedir el permiso de cámara
    expect(pdf).toEqual({ usaCamara: false, acepta: 'application/pdf' });

    // Al negar el permiso o cancelar, el campo cambia sin archivo: la hoja sigue abierta y no se envía nada
    const campo = hoja.querySelector<HTMLInputElement>('input[capture]')!;
    campo.dispatchEvent(new Event('change', { bubbles: true }));
    await app.reposo();
    expect(app.uno('[role=dialog]:not([inert])').textContent).toContain('Elegir un PDF');
    expect(app.veces('POST /movil/solicitudes/9/documentos')).toBe(0);
  });

  it.each([
    ['APROBADO', '¡Tu solicitud fue preaprobada!'],
    ['SUJETO_VERIFICACION', 'necesita una revisión adicional del comité'],
    ['RECHAZADO', 'no fue aprobada esta vez'],
  ])('comunica el dictamen %s', async (dictamen, texto) => {
    const app = await abrir(
      { idEtapa: 2, idSubetapa: '2.1' },
      { 'POST /movil/solicitudes/9/envio': { resultado: { dictamen } } },
    );
    await app.ver('Lista para evaluación');
    await app.pulsar('Enviar a evaluación');
    await app.ver(texto);
  });

  it('mientras se evalúa no ofrece reenviar y muestra el dictamen cuando llega', async () => {
    const app = await abrir({ idEtapa: 3, idSubetapa: '3.1' });
    await app.ver('Estamos evaluando tu solicitud');
    expect(app.texto).not.toContain('Enviar a evaluación');
    app.respuestas['GET /movil/solicitudes/9'] = solicitud({
      idEtapa: 4,
      idSubetapa: '4.1',
      dictamen: 'SUJETO_VERIFICACION',
    });
    await vi.waitFor(() => expect(app.texto).toContain('En revisión del comité'), 5000);
  }, 10_000);

  it('bloquea ambas decisiones mientras se procesa el rechazo de la oferta', async () => {
    const app = await abrir({
      idEtapa: 5,
      idSubetapa: '5.1',
      estado: 'APROBADA',
      condicion: CONDICION,
    });
    await app.pulsar('Revisar y aceptar');
    await app.ver('Acepto la oferta');
    let responder!: (respuesta: Response) => void;
    const pendiente = new Promise<Response>((resolve) => {
      responder = resolve;
    });
    const red = vi.fn(() => pendiente);
    vi.stubGlobal('fetch', red);
    await app.pulsar('No me interesa');
    await app.ver('Cerrando…');
    const botones = [...app.raiz.querySelectorAll('button')];
    const aceptar = botones.find((b) => b.textContent?.includes('Acepto la oferta'));
    const rechazar = botones.find((b) => b.textContent?.includes('Cerrando…'));
    expect(aceptar?.disabled).toBe(true);
    expect(rechazar?.disabled).toBe(true);
    aceptar?.click();
    expect(red).toHaveBeenCalledOnce();
    responder(Response.json({ detail: 'Reintenta el rechazo.' }, { status: 409 }));
    await app.ver('Reintenta el rechazo.');
    // Siguen bloqueados mientras se recarga la solicitud
    await vi.waitFor(() => expect(aceptar?.disabled).toBe(false), { timeout: 4000 });
    expect(rechazar?.disabled).toBe(false);
  });
  it.each([
    [
      { tasa: 0.0123, valor: 9.84, debitado: false },
      '$9.84 (1,23 % del monto)',
      'Se descuenta del monto',
    ],
    [{ tasa: null, valor: null, debitado: false }, 'Por confirmar', 'aún no define la tasa'],
  ])(
    'la oferta muestra el seguro antes de aceptarla: %o',
    async (seguroDesgravamen, valor, nota) => {
      const app = await abrir({
        idEtapa: 5,
        idSubetapa: '5.1',
        estado: 'APROBADA',
        condicion: { ...CONDICION, seguroDesgravamen },
      });
      await app.pulsar('Revisar y aceptar');
      await app.ver('Seguro de desgravamen');
      await app.ver(valor);
      await app.ver(nota);
    },
  );

  it('muestra el error de la última decisión sobre la oferta', async () => {
    const app = await abrir(
      { idEtapa: 5, idSubetapa: '5.1', estado: 'APROBADA', condicion: CONDICION },
      {
        'POST /movil/solicitudes/9/aceptacion': fallo(409, 'La oferta venció.'),
        'PATCH /movil/solicitudes/9': fallo(409, 'Reintenta el rechazo.'),
      },
    );
    await app.pulsar('Revisar y aceptar');
    await app.pulsar('Acepto la oferta');
    await app.ver('La oferta venció.');
    await app.pulsar('No me interesa');
    await app.ver('Reintenta el rechazo.');
    expect(app.texto).not.toContain('La oferta venció.');
    app.respuestas['POST /movil/solicitudes/9/aceptacion'] = fallo(409, 'La versión cambió.');
    await app.pulsar('Acepto la oferta');
    await app.ver('La versión cambió.');
    expect(app.texto).not.toContain('Reintenta el rechazo.');
    expect(app.veces('POST /movil/solicitudes/9/aceptacion')).toBe(2);
    expect(app.veces('PATCH /movil/solicitudes/9')).toBe(1);
  });

  it('el socio acepta o rechaza su oferta', async () => {
    const app = await abrir(
      { idEtapa: 5, idSubetapa: '5.1', estado: 'APROBADA', condicion: CONDICION },
      {
        'POST /movil/solicitudes/9/aceptacion': fallo(409, 'La oferta venció.'),
        'PATCH /movil/solicitudes/9': {},
      },
    );
    await app.ver('$800.00 con una cuota de $90.00 durante 10 meses.');
    await app.pulsar('Revisar y aceptar');
    await app.ver('$900.00'); // total a pagar: 10 × 90
    await app.pulsar('Acepto la oferta');
    await app.ver('La oferta venció.');
    await app.pulsar('No me interesa');
    await app.ver('Rechazaste la oferta.');
    expect(app.enviada('PATCH /movil/solicitudes/9').cuerpo).toMatchObject({ estado: 'DESISTIDA' });
    app.respuestas['POST /movil/solicitudes/9/aceptacion'] = {};
    await app.pulsar('Revisar y aceptar');
    await app.pulsar('Acepto la oferta');
    await app.ver('Oferta aceptada.');
    expect(app.enviada('POST /movil/solicitudes/9/aceptacion').cuerpo).toEqual({ version: 1 });
  });

  describe('si cambian las condiciones de la oferta', () => {
    afterEach(() => vi.restoreAllMocks());

    const OFERTA = { idEtapa: 5, idSubetapa: '5.1', estado: 'APROBADA' };
    const ACEPTAR = 'POST /movil/solicitudes/9/aceptacion';
    const CASILLA = 'Revisé las nuevas condiciones';
    const AVISO = 'Tu asesor cambió las condiciones';
    const version = (n: number, montoAprobado: number) =>
      solicitud({ ...OFERTA, condicion: { ...CONDICION, montoAprobado, version: n } });
    const boton = (app: App, texto: string) =>
      [...app.raiz.querySelectorAll('button')].find((b) => b.textContent?.includes(texto))!;
    const abrirOferta = async (mas: Record<string, unknown> = {}) => {
      const app = await abrir({ ...OFERTA, condicion: CONDICION }, mas);
      await app.pulsar('Revisar y aceptar');
      expect(app.texto).not.toContain(CASILLA);
      return app;
    };

    it('tras el 409 carga la nueva y pide confirmar antes de aceptarla', async () => {
      const app = await abrirOferta({ [ACEPTAR]: fallo(409, 'Las condiciones cambiaron.') });
      app.respuestas['GET /movil/solicitudes/9'] = version(2, 700);
      await app.pulsar('Acepto la oferta');
      await app.ver(AVISO);
      await app.ver('$700.00');
      expect(app.texto).not.toContain('Las condiciones cambiaron.'); // era de la oferta anterior
      expect(boton(app, 'Acepto la oferta').disabled).toBe(true);
      expect(boton(app, 'No me interesa').disabled).toBe(false);

      // Cerrar y volver a abrir no se salta la confirmación
      await app.pulsar('Cerrar');
      await app.pulsar('Revisar y aceptar');
      expect(boton(app, 'Acepto la oferta').disabled).toBe(true);

      app.respuestas[ACEPTAR] = {};
      await app.pulsar(CASILLA);
      await app.pulsar('Acepto la oferta');
      await app.ver('Oferta aceptada.');
      expect(app.veces(ACEPTAR)).toBe(2);
      expect(app.enviada(ACEPTAR).cuerpo).toEqual({ version: 2 });
    });

    it('no deja decidir mientras se carga la oferta nueva', async () => {
      const app = await abrirOferta({ [ACEPTAR]: fallo(409, 'Las condiciones cambiaron.') });
      app.respuestas['GET /movil/solicitudes/9'] = version(2, 700);
      let abrirPaso!: () => void;
      const paso = new Promise<void>((resolve) => (abrirPaso = resolve));
      const red = globalThis.fetch;
      vi.stubGlobal('fetch', async (url: string, o: RequestInit) => {
        if (o.method === 'GET') await paso;
        return red(url, o);
      });
      await app.pulsar('Acepto la oferta');
      await app.ver('Las condiciones cambiaron.');
      expect(boton(app, 'Acepto la oferta').disabled).toBe(true);
      expect(boton(app, 'No me interesa').disabled).toBe(true);
      boton(app, 'Acepto la oferta').click();
      abrirPaso();
      await app.ver(AVISO);
      expect(app.veces(ACEPTAR)).toBe(1);
    });

    it('también avisa si la oferta cambia al volver a la app, sin error', async () => {
      const app = await abrirOferta({ [ACEPTAR]: {} });
      const ahora = Date.now();
      const reloj = vi.spyOn(Date, 'now').mockReturnValue(ahora);
      const volver = async (n: number, monto: number, segundos: number) => {
        app.respuestas['GET /movil/solicitudes/9'] = version(n, monto);
        reloj.mockReturnValue(ahora + segundos * 1000);
        window.dispatchEvent(new Event('visibilitychange'));
        await app.ver(`$${monto}.00`);
      };
      await volver(2, 700, 60);
      await app.ver(AVISO);
      await app.pulsar(CASILLA);
      expect(boton(app, 'Acepto la oferta').disabled).toBe(false);

      // La confirmación vale solo para la versión que se revisó
      await volver(3, 600, 120);
      expect(boton(app, 'Acepto la oferta').disabled).toBe(true);
      await app.pulsar(CASILLA);
      await app.pulsar('Acepto la oferta');
      await app.ver('Oferta aceptada.');
      expect(app.enviada(ACEPTAR).cuerpo).toEqual({ version: 3 });
    });
  });
});

describe('perfil', () => {
  it('revoca la autorización LOPDP solo tras confirmar y cierra la sesión', async () => {
    const vigente = {
      idConsentimiento: 3,
      fechaOtorgamiento: '2026-01-15',
      vigenteHasta: '2028-01-15',
      revocado: false,
    };
    const app = await App.abrir('/perfil', {
      'GET /movil/inicio': inicio({ consentimiento: vigente }),
      'GET /movil/consentimientos': [vigente],
      'GET /info/agencias': { agencias: [{ codigo: 'M', nombre: 'Agencia Matriz' }] },
      'GET /auth/demo': fallo(404),
      'POST /movil/consentimientos/3/revocacion': fallo(500),
    });
    await app.ver('Agencia Matriz');
    await app.pulsar('Revocar');
    await app.pulsar('Mantener autorización');
    expect(app.veces('POST /movil/consentimientos/3/revocacion')).toBe(0);
    await app.pulsar('Revocar');
    await app.pulsar('Sí, revocar');
    await app.ver('El servidor respondió 500.');
    app.respuestas['POST /movil/consentimientos/3/revocacion'] = [
      { ...vigente, revocado: true, fechaRevocacion: '2026-12-15' },
    ];
    await app.pulsar('Sí, revocar');
    await app.ver('Revocada el');

    await app.pulsar('Cerrar sesión');
    await app.ver('Tu crédito, en tu teléfono');
    expect(location.pathname).toBe('/ingreso');
    expect(sessionStorage.getItem(SESION)).toBeNull();
  });

  it.each([
    ['CREDENCIALES', false, 'verificada con tus credenciales'],
    ['PRESENCIAL', false, 'firmada en la agencia'],
    ['HUELLA', true, 'verificada con huella o rostro'],
    [null, false, 'sin método de verificación registrado'],
  ])('muestra la versión y la verificación %s', async (metodo, biometria, texto) => {
    const app = await App.abrir('/perfil', {
      'GET /movil/consentimientos': [
        {
          ...AUTORIZACION,
          metodoVerificacion: metodo,
          verificadoBiometria: biometria,
          revocado: false,
        },
      ],
    });
    await app.ver(`Versión 2026.1 · ${texto}`);
  });

  it('una autorización reemplazada no se revoca; sin una vigente se puede firmar otra', async () => {
    const anterior = { ...AUTORIZACION, revocado: false, reemplazado: true };
    const app = await App.abrir('/perfil', {
      'GET /movil/consentimientos': [anterior],
      'GET /textos/AUTORIZACION': TEXTO,
      'POST /movil/consentimientos': {},
    });
    await app.ver('Reemplazada por una más reciente');
    expect(app.raiz.querySelector('.lista .btn-peligro')).toBeNull();
    await app.pulsar('Leí y autorizo');
    app.respuestas['GET /movil/consentimientos'] = [
      { ...AUTORIZACION, idConsentimiento: 4, versionTexto: '2026.2', revocado: false },
      anterior,
    ];
    await app.pulsar('Firmar autorización');
    await app.ver('Versión 2026.2 · verificada con tus credenciales');
    expect(app.enviada('POST /movil/consentimientos').cuerpo).toEqual(firma());
    expect(app.texto).not.toContain('Leí y autorizo');
  });

  it('una autorización vencida o de una versión anterior no figura vigente y se firma la nueva', async () => {
    const app = await App.abrir('/perfil', {
      'GET /movil/inicio': inicio(), // sin autorización vigente
      'GET /movil/consentimientos': [{ ...AUTORIZACION, revocado: false }],
      'GET /textos/AUTORIZACION': TEXTO,
    });
    await app.ver('ya no está vigente');
    await app.ver('Firmar autorización');
    expect(app.texto).not.toContain('vigente hasta');
  });

  it.each([
    ['revocar', AUTORIZACION],
    ['firmar', null],
  ])('al %s la autorización vuelve a consultar las solicitudes', async (accion, actual) => {
    const lista = actual ? [{ ...actual, revocado: false }] : [];
    const app = await App.abrir('/derechos', {
      'GET /movil/pedidos': [],
      'GET /movil/solicitudes': [],
      'GET /movil/inicio': inicio({ consentimiento: actual }),
      'GET /movil/consentimientos': lista,
      'GET /textos/AUTORIZACION': TEXTO,
      'POST /movil/consentimientos': {},
      'POST /movil/consentimientos/3/revocacion': [],
    });
    await app.pulsar('Perfil');
    if (accion === 'revocar') {
      await app.pulsar('Revocar');
      await app.pulsar('Sí, revocar');
      await app.ver('Autorización revocada.');
    } else {
      await app.pulsar('Leí y autorizo');
      await app.pulsar('Firmar autorización');
      await app.ver('Firmaste tu autorización.');
    }
    await app.pulsar('Mis derechos');
    await vi.waitFor(() => expect(app.veces('GET /movil/solicitudes')).toBe(2));
  });

  it('al revocar avisa que las solicitudes en curso quedan en pausa', async () => {
    const app = await App.abrir('/perfil', {
      'GET /movil/consentimientos': [{ ...AUTORIZACION, revocado: false }],
    });
    await app.pulsar('Revocar');
    await app.ver('Tus solicitudes en curso quedarán en pausa');
  });

  it('sin autorizaciones lo dice', async () => {
    const app = await App.abrir('/perfil', { 'GET /movil/consentimientos': [] });
    await app.ver('No has firmado autorizaciones.');
    expect(app.raiz.querySelector('.lista .btn-peligro')).toBeNull(); // nada que revocar
  });
});

describe('formato', () => {
  it('muestra un guion cuando no hay dato y enmascara las cuentas', async () => {
    const f = await import('../formato');
    expect([f.dinero(null), f.pct(undefined), f.fecha(null), f.fechaLarga(''), f.fechaHora(null)]) //
      .toEqual(['—', '—', '—', '—', '—']);
    expect(f.pct(21.8)).toBe('21,80 %');
    expect(f.diasHasta(null)).toBeNull();
    expect(f.diasHasta(new Date().toISOString())).toBe(0);
    expect(f.ultimos4('2201000001')).toBe('•••• 0001');
  });
});

describe('biometría en interfaz (ADR 0009)', () => {
  const bytes = (s: string) => new Uint8Array([...s].map((c) => c.charCodeAt(0))).buffer;

  it('permite ingresar con huella o rostro desde /ingreso y valida la cédula', async () => {
    vi.stubGlobal('PublicKeyCredential', {
      isUserVerifyingPlatformAuthenticatorAvailable: vi.fn().mockResolvedValue(true),
    });
    Object.defineProperty(navigator, 'credentials', {
      configurable: true,
      value: {
        create: vi.fn(),
        get: vi.fn().mockResolvedValue({
          rawId: bytes('cred-1'),
          response: {
            clientDataJSON: bytes('{}'),
            authenticatorData: bytes('auth'),
            signature: bytes('sig'),
          },
        }),
      },
    });

    const app = await App.abrir(
      '/ingreso',
      {
        'GET /auth/demo': fallo(404),
        'POST /auth/biometria/verificar/opciones': {
          challenge: 'YWJjZA',
          rpId: 'localhost',
          timeout: 60000,
          userVerification: 'required',
          proposito: 'LOGIN',
          allowCredentials: [{ id: 'YWJj', type: 'public-key' }],
        },
        'POST /auth/biometria/verificar/validar': {
          token: 't-bio',
          expiraEn: 3600,
          usuario: { usuario: '******5752', nombre: 'María', rol: 'SOCIO', idSocio: 1 },
        },
        'GET /movil/inicio': inicio(),
      },
      false,
    );

    await app.ver('Ingresar con huella o rostro');
    await app.pulsar('Ingresar con huella o rostro');
    await app.ver('Escribe tu cédula de 10 dígitos');
    await app.llenar('Cédula', '1145525752');
    await app.pulsar('Ingresar con huella o rostro');
    await app.ver('Hola, Luz');
    vi.unstubAllGlobals();
  });

  it('permite activar biometría y confirmar LOPDP en /perfil', async () => {
    vi.stubGlobal('PublicKeyCredential', {
      isUserVerifyingPlatformAuthenticatorAvailable: vi.fn().mockResolvedValue(true),
    });
    Object.defineProperty(navigator, 'credentials', {
      configurable: true,
      value: {
        create: vi.fn().mockResolvedValue({
          rawId: bytes('cred-1'),
          response: {
            clientDataJSON: bytes('{}'),
            getPublicKey: () => bytes('spki'),
            getPublicKeyAlgorithm: () => -7,
          },
        }),
        get: vi.fn().mockResolvedValue({
          rawId: bytes('cred-1'),
          response: {
            clientDataJSON: bytes('{}'),
            authenticatorData: bytes('auth'),
            signature: bytes('sig'),
          },
        }),
      },
    });

    const app = await App.abrir('/perfil', {
      'GET /movil/inicio': inicio({ consentimiento: { idConsentimiento: 3 } }),
      'GET /movil/consentimientos': [
        {
          idConsentimiento: 3,
          versionTexto: '2026.1',
          fechaOtorgamiento: '2026-12-01',
          vigenteHasta: '2027-12-01',
          revocado: false,
          verificadoBiometria: false,
        },
      ],
      'GET /auth/biometria/credenciales': [],
      'POST /auth/biometria/registro/opciones': {
        challenge: 'YWJjZA',
        rp: { id: 'localhost', name: 'PJL' },
        user: { id: 'c29jaW8tMQ', name: '******5752', displayName: 'María' },
        pubKeyCredParams: [{ type: 'public-key', alg: -7 }],
        timeout: 60000,
        attestation: 'none',
        authenticatorSelection: { userVerification: 'required' },
        excludeCredentials: [],
      },
      'POST /auth/biometria/registro/verificar': {
        idCredencial: 1,
        metodoBiometrico: 'WEBAUTHN_PLATAFORMA',
        dispositivo: 'Android (BiometricPrompt)',
      },
      'POST /auth/biometria/verificar/opciones': {
        challenge: 'YWJjZA',
        rpId: 'localhost',
        timeout: 60000,
        userVerification: 'required',
        proposito: 'CONSENTIMIENTO_LOPDP',
        allowCredentials: [{ id: 'YWJj', type: 'public-key' }],
      },
      'POST /auth/biometria/verificar/validar': {
        verificadoBiometria: true,
        metodoVerificacion: 'WEBAUTHN_PLATAFORMA',
      },
      'DELETE /auth/biometria/credenciales/1': {},
    });

    await app.ver('Biometría del dispositivo');
    await app.pulsar('Activar huella o rostro');
    await app.ver('Ingresa tu clave actual');
    await app.llenar('Confirma tu clave actual', 'Pjl.2026');
    app.respuestas['GET /auth/biometria/credenciales'] = [
      {
        idCredencial: 1,
        dispositivo: 'Android (BiometricPrompt)',
        metodoBiometrico: 'WEBAUTHN_PLATAFORMA',
      },
    ];
    await app.pulsar('Activar huella o rostro');
    await app.ver('Huella / rostro activado');
    app.respuestas['GET /movil/consentimientos'] = [
      { ...AUTORIZACION, revocado: false, verificadoBiometria: true },
    ];
    await app.pulsar('Confirmar');
    await app.ver('confirmado con biometría');
    await app.ver('verificada con huella o rostro');
    expect(
      [...app.raiz.querySelectorAll('button')].map((b) => b.textContent?.trim()),
    ).not.toContain('Confirmar');
    app.respuestas['GET /auth/biometria/credenciales'] = [];
    await app.pulsar('Dar de baja');
    await app.ver('dado de baja');
    vi.unstubAllGlobals();
  });

  const INGLES = 'An unknown error occurred while talking to the credential manager.';
  const RETO = { challenge: 'YWJjZA', rpId: 'localhost', allowCredentials: [] };
  const sensor = (metodos: Record<string, unknown>) => {
    vi.stubGlobal('PublicKeyCredential', {
      isUserVerifyingPlatformAuthenticatorAvailable: () => Promise.resolve(true),
    });
    Object.defineProperty(navigator, 'credentials', { configurable: true, value: metodos });
  };

  it('si la huella falla al ingresar, lo dice en español y deja lista la clave', async () => {
    sensor({
      get: vi.fn().mockRejectedValueOnce(new DOMException(INGLES, 'NotReadableError')),
    });
    const app = await App.abrir(
      '/ingreso',
      {
        'POST /auth/biometria/verificar/opciones': RETO,
        'POST /auth/login': { token: 't', expiraEn: 60, usuario: { nombre: 'Luz' } },
        'GET /movil/inicio': inicio(),
      },
      false,
    );
    await app.llenar('Cédula', CEDULA);
    await app.pulsar('Ingresar con huella o rostro');
    await app.ver('Ingresa con tu clave.');
    expect(app.texto).not.toContain(INGLES);
    const clave = app.uno<HTMLInputElement>('input[autocomplete=current-password]');
    expect(document.activeElement).toBe(clave);
    expect(clave.getAttribute('aria-invalid')).toBe('false'); // no es un error de lo que escribió
    const descripcion = document.getElementById(clave.getAttribute('aria-describedby')!);
    expect(descripcion?.textContent).toContain('Ingresa con tu clave.');
    // Entra con cédula y clave, sin otro código
    await app.escribir(clave, 'Demo.1');
    clave.form!.requestSubmit();
    await app.ver('Hola, Luz');
    expect(app.enviada('POST /auth/login').cuerpo).toEqual({
      usuario: CEDULA,
      clave: 'Demo.1',
      app: 'movil',
    });
    expect(app.veces('POST /auth/biometria/verificar/validar')).toBe(0);
  });

  it('si no se puede activar o confirmar en el perfil, avisa, no cambia nada y sigue la sesión', async () => {
    const credencial = {
      rawId: bytes('c'),
      response: { clientDataJSON: bytes('{}'), getPublicKey: () => bytes('spki') },
    };
    const create = vi
      .fn()
      .mockRejectedValueOnce(new DOMException(INGLES, 'NotReadableError'))
      .mockResolvedValue(credencial);
    sensor({ create, get: () => Promise.reject(new DOMException(INGLES, 'NotAllowedError')) });
    const app = await App.abrir('/perfil', {
      'GET /movil/inicio': inicio({ consentimiento: AUTORIZACION }),
      'GET /movil/consentimientos': [{ ...AUTORIZACION, revocado: false }],
      'GET /auth/biometria/credenciales': [{ idCredencial: 1, dispositivo: 'Otro teléfono' }],
      'POST /auth/biometria/registro/opciones': {
        ...RETO,
        rp: {},
        user: { id: 'YQ' },
        excludeCredentials: [],
      },
      'POST /auth/biometria/registro/verificar': fallo(
        401,
        'Debes confirmar tu clave actual.',
        'NO_AUTORIZADO',
      ),
      'POST /auth/biometria/verificar/opciones': RETO,
    });
    const alerta = () => app.uno('[role=alert]').textContent;
    await app.llenar('Confirma tu clave actual', 'Otra.2026');
    await app.pulsar('Registrar otro dispositivo');
    await app.ver('Puedes seguir ingresando con tu clave.');
    expect(alerta()).toContain('no pudo activar la huella');
    expect(document.activeElement?.textContent).toContain('Registrar otro dispositivo');
    expect(app.veces('POST /auth/biometria/registro/verificar')).toBe(0);

    // Con el sensor listo pero la clave equivocada, el 401 es de la clave y no cierra la sesión
    await app.pulsar('Registrar otro dispositivo');
    await app.ver('Debes confirmar tu clave actual.');
    expect(sessionStorage.getItem(SESION)).not.toBeNull();

    await app.pulsar('Confirmar');
    await app.ver('Tu autorización sigue vigente.');
    expect(document.activeElement?.textContent).toContain('Confirmar');
    expect(app.texto).toContain('verificada con tus credenciales');
    expect(app.texto).not.toContain(INGLES);
    expect(app.veces('POST /auth/biometria/verificar/validar')).toBe(0);
  });
});

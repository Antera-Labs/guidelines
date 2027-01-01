import { HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { Subject } from 'rxjs';
import { beforeEach, describe, expect, it } from 'vitest';
import { Rol } from '../nucleo/api';
import { Pantalla, fallo, solicitud } from '../../pruebas/soporte';

beforeEach(() => sessionStorage.clear());

const PANEL = { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] };
const menu = (p: Pantalla) =>
  [...p.raiz.querySelectorAll('nav a')].map((a) => a.textContent?.trim());

describe('recaudos', () => {
  const LISTA = 'GET /recaudos';
  const recaudo = (cambios: Record<string, unknown> = {}) => ({
    idRecaudo: 4,
    idCredito: 7,
    monto: 120.5,
    comprobante: 'R-100',
    estado: 'PROPUESTO',
    propuestoPor: 'Gestor Uno',
    fecha: '2026-12-30T10:00:00',
    motivo: null,
    ...cambios,
  });

  it('Operaciones confirma un recaudo después de revisarlo', async () => {
    const POST = 'POST /recaudos/4/confirmacion';
    const p = await Pantalla.abrir('/recaudos', 'OPERACIONES', {
      [LISTA]: [recaudo()],
      [POST]: fallo(409, 'Otra persona debe resolver el recaudo que propusiste.', 'MISMA_PERSONA'),
    });
    expect(menu(p)).toContain('Recaudos');
    expect(p.enviada(LISTA).parametros).toEqual({ estado: 'PROPUESTO' });
    expect(p.texto).toContain('$120.50');
    expect(p.texto).toContain('R-100');
    expect(p.texto).toContain('Gestor Uno');
    await p.pulsar('Confirmar el recaudo R-100');
    expect(p.texto).toContain('Se registrará un pago de $120.50');
    expect(p.veces(POST)).toBe(0);
    await p.pulsar('Sí, confirmar');
    expect(p.texto).toContain('Otra persona debe resolver');
    p.respuestas[POST] = {};
    p.respuestas[LISTA] = [];
    await p.pulsar('Sí, confirmar');
    expect(p.texto).toContain('Recaudo confirmado');
    expect(p.texto).toContain('No hay recaudos');
  });

  it('rechaza con motivo y lo conserva si falla', async () => {
    const POST = 'POST /recaudos/4/rechazo';
    const p = await Pantalla.abrir('/recaudos', 'OPERACIONES', {
      [LISTA]: [recaudo()],
      [POST]: fallo(500),
    });
    await p.pulsar('Rechazar el recaudo R-100');
    expect(document.activeElement?.id).toBe('motivo-recaudo');
    await p.pulsar('Rechazar recaudo');
    expect(p.texto).toContain('mínimo 10 caracteres');
    expect(p.veces(POST)).toBe(0);
    await p.llenar('motivo-recaudo', ' No llegó el depósito ');
    await p.pulsar('Rechazar recaudo');
    expect(p.texto).toContain('El servidor respondió 500.');
    expect(p.uno<HTMLInputElement>('#motivo-recaudo').value).toBe(' No llegó el depósito ');
    p.respuestas[POST] = {};
    await p.pulsar('Rechazar recaudo');
    expect(p.enviada(POST).cuerpo).toEqual({ motivo: 'No llegó el depósito' });
  });

  it.each(['COBRANZA', 'CARTERA'] as Rol[])('%s los consulta sin resolverlos', async (rol) => {
    const p = await Pantalla.abrir('/recaudos', rol, {
      [LISTA]: [recaudo({ estado: 'RECHAZADO', motivo: 'No llegó el depósito' })],
    });
    await p.pulsar('Rechazados');
    expect(p.enviada(LISTA).parametros).toEqual({ estado: 'RECHAZADO' });
    expect(p.texto).toContain('No llegó el depósito');
    expect(p.raiz.querySelector('.tabla button')).toBeNull();
  });

  it.each(['ASESOR', 'ADMIN'] as Rol[])('%s no entra', async (rol) => {
    const p = await Pantalla.abrir('/recaudos', rol, { 'GET /panel': PANEL });
    expect(p.url).toBe('/panel');
    expect(menu(p)).not.toContain('Recaudos');
  });
});

describe('pedidos del titular', () => {
  const LISTA = 'GET /pedidos-titular';
  const PUT = 'PUT /pedidos-titular/1/respuesta';
  const pedido = (cambios: Record<string, unknown> = {}) => ({
    idPedido: 1,
    tipo: 'ELIMINACION',
    socio: 'Luz Prueba',
    agencia: 'Matriz',
    motivo: 'Ya no soy socia',
    estado: 'RECIBIDO',
    canal: 'MOVIL',
    fechaPedido: '2026-12-01T10:00:00',
    fechaLimite: '2026-12-16',
    diasRestantes: 3,
    ...cambios,
  });

  it('Cumplimiento responde con motivo; negar es el valor inicial', async () => {
    const p = await Pantalla.abrir('/pedidos-titular', 'CUMPLIMIENTO', {
      [LISTA]: [pedido()],
      [PUT]: fallo(422, 'Falta la política de conservación.'),
    });
    expect(menu(p)).toContain('Pedidos del titular');
    expect(p.enviada(LISTA).parametros).toEqual({ estado: 'RECIBIDO' });
    expect(p.texto).toContain('Quedan 3 días');
    await p.pulsar('Responder el pedido de Luz Prueba');
    expect(p.texto).toContain('Ya no soy socia');
    await p.pulsar('Enviar respuesta');
    expect(p.texto).toContain('Escribe la respuesta para el socio.');
    expect(p.veces(PUT)).toBe(0);
    await p.llenar('respuesta', ' Tienes un crédito vigente. ');
    await p.pulsar('Enviar respuesta');
    expect(p.texto).toContain('Falta la política de conservación.');
    p.respuestas[PUT] = {};
    p.respuestas[LISTA] = [];
    await p.pulsar('Enviar respuesta');
    expect(p.enviada(PUT).cuerpo).toEqual({
      resultado: 'NEGADO',
      respuesta: 'Tienes un crédito vigente.',
    });
    expect(p.texto).toContain('No hay pedidos');
  });

  it('la revisión de un rechazo la responde el comité, no Cumplimiento', async () => {
    const revision = pedido({ tipo: 'IMPUGNACION', idSolicitud: 9, diasRestantes: -2 });
    const c = await Pantalla.abrir('/pedidos-titular', 'CUMPLIMIENTO', { [LISTA]: [revision] });
    expect(c.texto).toContain('Venció hace 2 días');
    expect(c.texto).toContain('Lo responde el comité');
    expect(c.raiz.querySelector('.tabla button')).toBeNull();
  });

  it('el comité abre el expediente y acepta la revisión', async () => {
    const p = await Pantalla.abrir('/pedidos-titular', 'COMITE', {
      [LISTA]: [pedido({ tipo: 'IMPUGNACION', idSolicitud: 9 }), pedido({ idPedido: 2 })],
      [PUT]: {},
    });
    expect(p.raiz.querySelectorAll('.tabla button')).toHaveLength(1); // solo la revisión
    await p.pulsar('Responder el pedido de Luz Prueba');
    expect(p.uno('form a').getAttribute('href')).toBe('/solicitudes/9');
    expect(p.texto).toContain('vuelve al comité');
    await p.llenar('resultado', 'ACEPTADO');
    await p.llenar('respuesta', 'Revisaremos tu caso.');
    await p.pulsar('Enviar respuesta');
    expect(p.enviada(PUT).cuerpo.resultado).toBe('ACEPTADO');
  });

  it('el jefe de agencia sigue los de su agencia sin responderlos', async () => {
    const p = await Pantalla.abrir('/pedidos-titular', 'JEFE_AGENCIA', {
      [LISTA]: [
        pedido({ diasRestantes: 0 }),
        pedido({
          idPedido: 2,
          estado: 'RESUELTO',
          resultado: 'NEGADO',
          respuesta: 'Tienes un crédito vigente.',
        }),
      ],
    });
    expect(p.texto).toContain('Vence hoy');
    expect(p.texto).toContain('Tienes un crédito vigente.');
    expect(p.raiz.querySelector('.tabla button')).toBeNull();
  });

  it('el asesor registra en agencia el pedido de un socio, con respaldo', async () => {
    const POST = 'POST /pedidos-titular';
    const p = await Pantalla.abrir('/pedidos-titular', 'ASESOR', {
      'GET /core/socios/1100000007': {
        core: { nombres: 'Luz', apellidos: 'Prueba' },
        ficha: { idSocio: 8, cedula: '1100000007' },
      },
      [POST]: fallo(409, 'Ya hay un pedido igual en trámite.', 'PEDIDO_ABIERTO'),
    });
    expect(p.veces(LISTA)).toBe(0); // no lee la bandeja
    await p.llenar('cedula-pedido', '1100000007');
    await p.pulsar('Buscar socio');
    expect(p.texto).toContain('Luz Prueba');
    await p.llenar('tipo-pedido', 'RECTIFICACION');
    await p.pulsar('Registrar pedido');
    expect(p.texto).toContain('Escribe el motivo del socio');
    await p.llenar('motivo-pedido', 'La dirección está mal');
    await p.pulsar('Registrar pedido');
    expect(p.texto).toContain('Escribe el respaldo');
    expect(p.veces(POST)).toBe(0);
    await p.llenar('respaldo-pedido', 'Carta 15');
    await p.pulsar('Registrar pedido');
    expect(p.texto).toContain('Ya hay un pedido igual en trámite.');
    p.respuestas[POST] = { idPedido: 5 };
    await p.pulsar('Registrar pedido');
    expect(p.enviada(POST).cuerpo).toEqual({
      idSocio: 8,
      tipo: 'RECTIFICACION',
      motivo: 'La dirección está mal',
      respaldo: 'Carta 15',
    });
    expect(p.texto).toContain('Pedido registrado');
  });

  it('una búsqueda anterior no pisa la que sigue en curso', async () => {
    const primera = new Subject<HttpResponse<unknown>>();
    const segunda = new Subject<HttpResponse<unknown>>();
    const cola = [primera, segunda];
    const p = await Pantalla.abrir('/pedidos-titular', 'ASESOR', {
      'GET /core/socios/1100000007': () => cola.shift(),
    });
    await p.llenar('cedula-pedido', '1100000007');
    const buscar = async () => {
      p.uno('form').dispatchEvent(new Event('submit', { cancelable: true }));
      await p.reposo();
    };
    await buscar();
    await buscar();
    primera.error(new HttpErrorResponse({ status: 500 }));
    await p.reposo();
    expect(p.boton('Buscar socio').disabled).toBe(true);
    expect(p.texto).not.toContain('El servidor respondió 500.');
  });

  it('avisa si la bandeja falla y permite reintentar', async () => {
    const p = await Pantalla.abrir('/pedidos-titular', 'CUMPLIMIENTO', { [LISTA]: fallo(500) });
    expect(p.texto).toContain('El servidor respondió 500.');
    p.respuestas[LISTA] = [];
    await p.pulsar('Reintentar');
    expect(p.texto).toContain('No hay pedidos');
  });

  it.each(['COBRANZA', 'ADMIN'] as Rol[])('%s no entra', async (rol) => {
    const p = await Pantalla.abrir('/pedidos-titular', rol, { 'GET /panel': PANEL });
    expect(p.url).toBe('/panel');
  });
});

describe('trámites del socio en el expediente', () => {
  const abrir = async (
    rol: Rol,
    cambios: Record<string, unknown> = {},
    mas: Record<string, unknown> = {},
  ) => {
    const p = await Pantalla.abrir('/solicitudes/9', rol, {
      'GET /solicitudes/9': {
        ...solicitud(9),
        idSocio: 8,
        idEtapa: 1,
        idSubetapa: '1.3',
        correoAvisos: 'luz@ejemplo.test',
        celular: '0990000000',
        idConsentimiento: 3,
        autorizacionAbierta: true,
        autorizacion: {
          fechaOtorgamiento: '2026-01-15',
          vigenteHasta: '2028-01-15',
          canal: 'MOVIL',
        },
        impugnacion: { disponible: false, pedido: null },
        documentos: [],
        decisiones: [],
        lineaTiempo: [],
        factores: [],
        tieneConsentimiento: true,
        ...cambios,
      },
      ...mas,
    });
    await p.pulsar('Datos y buró');
    return p;
  };
  const PEDIR = 'POST /socios/8/contacto';
  const CONFIRMAR = 'POST /socios/8/contacto/confirmacion';
  const CAMBIO = { idCambio: 7, expira: '2026-12-31T10:15:00', enviadoA: 'l***@ejemplo.test' };

  it('cambia el contacto con el código que recibe el socio', async () => {
    const p = await abrir(
      'ASESOR',
      {},
      { [PEDIR]: CAMBIO, [CONFIRMAR]: fallo(422, 'Código errado.') },
    );
    await p.pulsar('Enviar código al socio');
    expect(p.texto).toContain('Escribe el correo o el celular nuevo.');
    await p.llenar('celular-nuevo', '12');
    await p.pulsar('Enviar código al socio');
    expect(p.texto).toContain('10 dígitos');
    expect(p.veces(PEDIR)).toBe(0);
    await p.llenar('celular-nuevo', '0980000000');
    await p.pulsar('Enviar código al socio');
    expect(p.enviada(PEDIR).cuerpo).toEqual({ celular: '0980000000' });
    expect(p.texto).toContain('l***@ejemplo.test');
    expect(document.activeElement?.id).toBe('codigo-contacto');
    await p.llenar('codigo-contacto', '12');
    await p.pulsar('Confirmar cambio');
    expect(p.texto).toContain('El código tiene 6 dígitos.');
    await p.llenar('codigo-contacto', '123456');
    await p.pulsar('Confirmar cambio');
    expect(p.texto).toContain('Código errado.');
    p.respuestas[CONFIRMAR] = {};
    await p.pulsar('Confirmar cambio');
    expect(p.enviada(CONFIRMAR).cuerpo).toEqual({ idCambio: 7, codigo: '123456' });
    expect(p.texto).toContain('Contacto actualizado');
    expect(p.veces('GET /solicitudes/9')).toBe(2);
  });

  it('sin correo registrado solo el jefe de agencia lo cambia, con motivo', async () => {
    const a = await abrir('ASESOR', { correoAvisos: null });
    expect(a.texto).toContain('lo registra el Jefe de Agencia');
    expect(a.raiz.querySelector('#correo-nuevo')).toBeNull();
  });

  it('el jefe de agencia registra el primer correo con su motivo', async () => {
    const p = await abrir('JEFE_AGENCIA', { correoAvisos: null }, { [PEDIR]: CAMBIO });
    await p.llenar('correo-nuevo', 'nuevo@ejemplo.test');
    await p.pulsar('Enviar código al socio');
    expect(p.texto).toContain('Escribe el motivo');
    await p.llenar('motivo-contacto', 'Cédula revisada en ventanilla');
    await p.pulsar('Enviar código al socio');
    expect(p.enviada(PEDIR).cuerpo).toEqual({
      correo: 'nuevo@ejemplo.test',
      motivo: 'Cédula revisada en ventanilla',
    });
  });

  it('revoca la autorización en agencia con respaldo y confirmación', async () => {
    const POST = 'POST /socios/8/consentimiento/revocacion';
    const p = await abrir('ASESOR', {}, { [POST]: {} });
    await p.pulsar('Revocar la autorización');
    expect(p.texto).toContain('Escribe el respaldo');
    await p.llenar('respaldo-revocacion', 'Acta 20');
    await p.pulsar('Revocar la autorización');
    expect(p.texto).toContain('Solo el socio podrá firmar otra, desde la app');
    expect(p.veces(POST)).toBe(0);
    p.respuestas['GET /solicitudes/9'] = {
      ...(p.respuestas['GET /solicitudes/9'] as object),
      estado: 'SUSPENDIDA',
      autorizacionAbierta: false,
      autorizacion: null, // la solicitud conserva su idConsentimiento
    };
    await p.pulsar('Sí, revocar');
    expect(p.enviada(POST).cuerpo).toEqual({ respaldo: 'Acta 20' });
    expect(p.texto).toContain('Solicitud en pausa');
    expect(p.raiz.querySelector('#respaldo-revocacion')).toBeNull();
    expect(p.texto).toContain('Sin autorización vigente');
  });

  it('el respaldo tiene al menos 5 caracteres', async () => {
    const p = await abrir('ASESOR');
    await p.llenar('respaldo-revocacion', 'A-1');
    await p.pulsar('Revocar la autorización');
    expect(p.texto).toContain('mínimo 5 caracteres');
    expect(p.raiz.textContent).not.toContain('Sí, revocar');
    await p.llenar('respaldo-pedido', 'A-1');
    await p.pulsar('Registrar pedido');
    expect(p.veces('POST /pedidos-titular')).toBe(0);
  });

  it('un doble envío registra el pedido una sola vez', async () => {
    const POST = 'POST /pedidos-titular';
    const p = await abrir('ASESOR', {}, { [POST]: {} });
    await p.llenar('respaldo-pedido', 'Carta 16');
    const form = p.uno('pjl-registro-pedido form');
    form.dispatchEvent(new Event('submit', { cancelable: true }));
    form.dispatchEvent(new Event('submit', { cancelable: true }));
    await p.reposo();
    expect(p.veces(POST)).toBe(1);
  });

  it('al pasar a otro expediente no conserva lo escrito sobre el socio anterior', async () => {
    const p = await abrir('ASESOR');
    p.respuestas['GET /solicitudes/10'] = {
      ...(p.respuestas['GET /solicitudes/9'] as object),
      idSolicitud: 10,
      idSocio: 11,
    };
    await p.llenar('respaldo-revocacion', 'Acta 20');
    await p.pulsar('Revocar la autorización');
    await p.llenar('motivo-pedido', 'Cambió su dirección');
    await p.ir('/solicitudes/10');
    expect(p.uno<HTMLInputElement>('#respaldo-revocacion').value).toBe('');
    expect(p.uno<HTMLTextAreaElement>('#motivo-pedido').value).toBe('');
    expect(p.texto).not.toContain('Sí, revocar');
  });

  it('registra la revisión de un rechazo desde el expediente', async () => {
    const POST = 'POST /pedidos-titular';
    const p = await abrir(
      'JEFE_AGENCIA',
      { estado: 'RECHAZADA', impugnacion: { disponible: true, pedido: null } },
      { [POST]: {} },
    );
    await p.llenar('tipo-pedido', 'IMPUGNACION');
    await p.llenar('motivo-pedido', 'Cambió su ingreso');
    await p.llenar('respaldo-pedido', 'Carta 16');
    await p.pulsar('Registrar pedido');
    expect(p.enviada(POST).cuerpo).toEqual({
      idSocio: 8,
      tipo: 'IMPUGNACION',
      idSolicitud: 9,
      motivo: 'Cambió su ingreso',
      respaldo: 'Carta 16',
    });
    expect(p.veces('GET /solicitudes/9')).toBe(2);
  });

  it('la revisión no se ofrece en un rechazo que no la admite', async () => {
    const p = await abrir('ASESOR', { estado: 'RECHAZADA' });
    const tipos = [...p.uno<HTMLSelectElement>('#tipo-pedido').options].map((o) => o.value);
    expect(tipos).toContain('ACCESO');
    expect(tipos).not.toContain('IMPUGNACION');
  });

  it.each(['ANALISTA', 'ADMIN', 'OPERACIONES'] as Rol[])('%s no los ve', async (rol) => {
    const p = await abrir(rol);
    expect(p.texto).not.toContain('Trámites del socio');
  });
});

describe('acciones de negocio sin administración', () => {
  const base = {
    ...solicitud(9),
    idSocio: 8,
    idEtapa: 5,
    idSubetapa: '5.1',
    documentos: [],
    decisiones: [],
    lineaTiempo: [],
    factores: [],
    tieneConsentimiento: true,
    autorizacionAbierta: true,
  };
  const ofertada = { montoAprobado: 500, plazoAprobado: 6, versionOferta: 1 };
  it.each([
    ['1.2', { estado: 'EN_PROCESO', idEtapa: 1, idSubetapa: '1.2' }],
    ['1.3', { estado: 'EN_PROCESO', idEtapa: 1, idSubetapa: '1.3' }],
    ['por derivar', { dictamen: 'SUJETO_VERIFICACION', idEtapa: 4, idSubetapa: '4.1' }],
    ['en comité', { estado: 'EN_COMITE', idEtapa: 4, idSubetapa: '4.2' }],
    ['por definir la oferta', { estado: 'APROBADA', idEtapa: 4, idSubetapa: '4.3' }],
    ['ofertada', { estado: 'APROBADA', ...ofertada }],
    [
      'firmada',
      {
        estado: 'APROBADA',
        ...ofertada,
        contratoFirmado: true,
        pagareFirmado: true,
        garantiasConstituidas: true,
      },
    ],
    ['acreditando', { estado: 'ACREDITANDO' }],
    ['desembolsada', { estado: 'DESEMBOLSADA', idEtapa: 6 }],
    ['suspendida', { estado: 'SUSPENDIDA', idEtapa: 4, idSubetapa: '4.2' }],
  ])('ADMIN lee la solicitud %s sin poder operarla', async (_, cambios) => {
    const p = await Pantalla.abrir('/solicitudes/9', 'ADMIN', {
      'GET /solicitudes/9': { ...base, ...cambios },
    });
    const paso = p.uno('.siguiente');
    expect(paso.querySelector('form, input')).toBeNull();
    const botones = [...paso.querySelectorAll('button')].map((b) => b.textContent?.trim());
    expect(botones).toEqual([]);
  });

  it('ADMIN no crea solicitudes ni registra pagos o cobranza', async () => {
    const p = await Pantalla.abrir('/solicitudes/nueva', 'ADMIN', {
      'GET /panel': PANEL,
      'GET /cartera/7': { estado: 'VIGENTE', tabla: [], pagos: [], gestiones: [], alertas: [] },
    });
    expect(p.url).toBe('/panel');
    expect(menu(p)).not.toContain('Nueva solicitud');
    expect(p.texto).not.toContain('Nueva solicitud');
    await p.ir('/cartera/7');
    expect(p.raiz.querySelector('.lateral form')).toBeNull();
    expect(p.inesperadas).toEqual([]); // tampoco pide la lista de gestores
  });
});

describe('solicitud suspendida', () => {
  it('se filtra y se lee en la bandeja', async () => {
    const p = await Pantalla.abrir('/solicitudes', 'ASESOR', {
      'GET /solicitudes': [solicitud(1, { estado: 'SUSPENDIDA' })],
    });
    expect(p.texto).toContain('En pausa · sin autorización');
    await p.llenar('estado', 'SUSPENDIDA');
    expect(p.url).toContain('SUSPENDIDA');
  });
});

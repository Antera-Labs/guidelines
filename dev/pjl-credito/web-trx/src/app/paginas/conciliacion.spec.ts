import { beforeEach, describe, expect, it } from 'vitest';
import { Rol } from '../nucleo/api';
import { Pantalla, fallo } from '../../pruebas/soporte';

beforeEach(() => sessionStorage.clear());

const OPS = 'GET /operaciones-core';
const MSG = 'GET /mensajes-salida';
const REENVIO = 'POST /mensajes-salida/4/reenvio';
const operacion = {
  idOperacion: 1,
  tipo: 'ACREDITACION',
  idSolicitud: 9,
  idCredito: null,
  cuenta: '4321',
  monto: 500,
  estado: 'POR_CONFIRMAR',
  intentos: 2,
  creada: '2026-12-30T10:00:00',
  actualizada: '2026-12-30T11:00:00',
};
const mensaje = {
  idMensaje: 4,
  tipo: 'ASIENTO',
  claveAgregado: 'CR-9',
  intentos: 5,
  ultimoError: 'ESB sin respuesta',
  creado: '2026-12-30T10:00:00',
};
const menu = (p: Pantalla) =>
  [...p.raiz.querySelectorAll('nav a')].map((a) => a.textContent?.trim());

describe('conciliación', () => {
  it('Operaciones ve lo pendiente y reenvía un mensaje con motivo', async () => {
    const p = await Pantalla.abrir('/conciliacion', 'OPERACIONES', {
      [OPS]: [operacion],
      [MSG]: [mensaje],
      [REENVIO]: {},
    });
    expect(menu(p)).toContain('Conciliación');
    expect(p.enviada(MSG).parametros).toEqual({ estado: 'FALLIDO' });
    expect(p.texto).toContain('•••• 4321');
    expect(p.texto).toContain('ESB sin respuesta');

    await p.pulsar('Reenviar el mensaje 4');
    expect(document.activeElement?.id).toBe('motivo-reenvio');
    await p.pulsar('Confirmar reenvío');
    expect(p.texto).toContain('mínimo 10 caracteres');
    expect(p.veces(REENVIO)).toBe(0);
    await p.llenar('motivo-reenvio', ' El ESB ya responde ');
    p.respuestas[MSG] = [];
    await p.pulsar('Confirmar reenvío');
    expect(p.enviada(REENVIO).cuerpo).toEqual({ motivo: 'El ESB ya responde' });
    expect(p.texto).toContain('No hay mensajes fallidos');
  });

  it('un error al reenviar conserva el motivo', async () => {
    const p = await Pantalla.abrir('/conciliacion', 'OPERACIONES', {
      [OPS]: [],
      [MSG]: [mensaje],
      [REENVIO]: fallo(409, 'El mensaje ya se reenvió.'),
    });
    expect(p.texto).toContain('No hay operaciones por confirmar');
    await p.pulsar('Reenviar el mensaje 4');
    await p.llenar('motivo-reenvio', 'El ESB ya responde');
    await p.pulsar('Confirmar reenvío');
    expect(p.texto).toContain('El mensaje ya se reenvió.');
    expect(p.uno<HTMLInputElement>('#motivo-reenvio').value).toBe('El ESB ya responde');
  });

  it('Riesgos solo lee las operaciones', async () => {
    const p = await Pantalla.abrir('/conciliacion', 'RIESGO', { [OPS]: [operacion] });
    expect(p.texto).toContain('•••• 4321');
    expect(p.texto).not.toContain('Mensajes fallidos');
    expect(p.veces(MSG)).toBe(0);
  });

  it('muestra la carga y el error, y permite reintentar', async () => {
    const p = await Pantalla.abrir('/conciliacion', 'RIESGO', {
      [OPS]: fallo(500, 'El core no responde.'),
    });
    expect(p.uno('[role=alert]').textContent).toContain('El core no responde.');
    p.respuestas[OPS] = [operacion];
    await p.pulsar('Reintentar');
    expect(p.raiz.querySelector('[role=alert]')).toBeNull();
    expect(p.texto).toContain('•••• 4321');
  });

  it.each(['ANALISTA', 'ADMIN'] as Rol[])('%s no entra ni la ve en el menú', async (rol) => {
    const p = await Pantalla.abrir('/conciliacion', rol, {
      'GET /panel': { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] },
    });
    expect(p.url).toBe('/panel');
    expect(menu(p)).not.toContain('Conciliación');
  });
});

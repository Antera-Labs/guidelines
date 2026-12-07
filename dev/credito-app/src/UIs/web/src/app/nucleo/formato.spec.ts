import { describe, expect, it } from 'vitest';
import {
  OperacionSinConfirmar,
  avisoKyc,
  descripcionSinConfirmar,
  dinero,
  enmascarar,
  porcentaje,
} from './formato';

// Prueba de humo: confirma que el runner (Vitest con @angular/build:unit-test)
// funciona en local y en el CI. Las pruebas de cada pantalla quedan para el equipo.
describe('formato', () => {
  it('muestra montos en dólares y un guion cuando no hay valor', () => {
    expect(dinero(80000)).toBe('$80,000.00');
    expect(dinero(null)).toBe('—');
  });

  it('muestra porcentajes con coma decimal', () => {
    expect(porcentaje(24.09, 2)).toBe('24,09 %');
  });

  it('deja visibles solo los 4 últimos dígitos de la cédula (LOPDP)', () => {
    expect(enmascarar('1104567890')).toBe('•••• 7890');
  });

  it('avisa el resultado real de la validación de identidad (A3)', () => {
    expect(avisoKyc('APROBADO').tipo).toBe('ok');
    expect(avisoKyc('OBSERVADO')).toEqual(expect.objectContaining({ tipo: 'error' }));
    expect(avisoKyc('OBSERVADO').texto).toContain('observada');
    expect(avisoKyc('RECHAZADO').texto).toContain('cerrada');
    expect(avisoKyc(undefined).tipo).toBe('error');
  });

  it('explica cada operación sin confirmar con el core', () => {
    const base: OperacionSinConfirmar = {
      tipo: 'PAGO',
      idSolicitud: null,
      idCredito: 5,
      numero: 'OP-00000005',
      socio: 'Socio',
      monto: 120,
      estado: 'REVERSO_PENDIENTE',
      desde: '2026-12-07T10:00:00',
      mensaje: null,
    };
    expect(descripcionSinConfirmar(base)).toContain('por devolver al socio');
    expect(descripcionSinConfirmar({ ...base, estado: 'DEBITADO' })).toContain('sin registrar');
    expect(
      descripcionSinConfirmar({
        ...base,
        tipo: 'DESEMBOLSO',
        estado: 'DESEMBOLSANDO',
        monto: 1500,
      }),
    ).toContain('Desembolso de $1,500.00');
  });
});

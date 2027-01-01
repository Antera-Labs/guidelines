import { beforeEach, describe, expect, it } from 'vitest';
import { Pantalla, fallo } from '../../pruebas/soporte';
import { TEXTO } from '../../pruebas/textos';

beforeEach(() => sessionStorage.clear());

const CEDULA = '1100000007'; // sintética: solo cumple el dígito verificador
const CLAVE = 'pjl.web.borradores.asesor';
const PRODUCTOS = [
  {
    idProducto: 7,
    codigo: 'C-1',
    nombre: 'Consumo',
    segmento: 'CONSUMO',
    montoMinimo: 500,
    montoMaximo: 10000,
    plazoMaximoMeses: 48,
    tasaReferencial: 15,
  },
  {
    idProducto: 25,
    codigo: 'M-1',
    nombre: 'Nanocrédito',
    segmento: 'MICROCREDITO',
    subsegmento: 'Minorista',
    montoMinimo: 50,
    montoMaximo: 300,
    plazoMaximoMeses: 6,
    tasaReferencial: 22,
  },
];
const SOCIO = {
  core: { nombres: 'Luz', apellidos: 'Prueba' },
  ficha: {
    nombres: 'Luz',
    fechaNacimiento: '1990-01-01T00:00:00',
    estadoCivil: 'CASADO',
    celular: '0990000000',
    correo: null,
  },
};
const abrir = (mas: Record<string, unknown> = {}, ruta = '/solicitudes/nueva') =>
  Pantalla.abrir(ruta, 'ASESOR', {
    'GET /catalogos/productos': PRODUCTOS,
    'GET /textos/AUTORIZACION': TEXTO,
    [`GET /core/socios/${CEDULA}`]: SOCIO,
    'GET /solicitudes/77': fallo(404),
    ...mas,
  });
const error = (p: Pantalla) =>
  [...p.raiz.querySelectorAll('.error')].map((e) => e.textContent?.trim()).join(' | ');

async function llenarNumeros(p: Pantalla, valor: number) {
  for (const i of p.raiz.querySelectorAll<HTMLInputElement>('input[type=number]')) {
    i.value = String(valor);
    i.dispatchEvent(new Event('input'));
  }
  await p.reposo();
}

async function llenarPaso1(p: Pantalla) {
  await p.llenar('cedula', CEDULA);
  await p.pulsar('Buscar');
  await p.llenar('producto', 'Consumo');
  await p.llenar('monto', 1200);
  await p.llenar('plazo', 12);
  await p.llenar('destino', 'Mercadería');
}

describe('nueva solicitud', () => {
  it('valida la cédula y los límites del tarifario antes de avanzar', async () => {
    const p = await abrir({ 'GET /core/socios/1100000007': fallo(404, 'No es socio.') });
    await p.llenar('cedula', '1234567890');
    await p.pulsar('Buscar');
    expect(error(p)).toContain('La cédula no es válida');
    expect(p.veces(`GET /core/socios/${CEDULA}`)).toBe(0);
    await p.llenar('cedula', CEDULA);
    await p.pulsar('Buscar');
    expect(error(p)).toContain('No es socio.');

    await p.pulsar('Siguiente');
    expect(error(p)).toContain('Busca al socio en el core');
    expect(error(p)).toContain('Elige un producto');
    await p.llenar('producto', 'Nanocrédito');
    await p.llenar('monto', 5000);
    await p.llenar('plazo', 12);
    await p.pulsar('Siguiente');
    expect(error(p)).toContain('Entre $50 y $300.');
    expect(error(p)).toContain('Máximo 6 meses.');
    expect(error(p)).toContain('Describe el destino');
  });

  it('recorre los ocho pasos, con cónyuge, y registra la solicitud', async () => {
    const p = await abrir({
      [`GET /core/socios/${CEDULA}`]: { core: SOCIO.core, ficha: null }, // socio nuevo: sin ficha local
      'POST /solicitudes': fallo(422, 'Falta un dato.'),
    });
    await llenarPaso1(p);
    expect(p.uno('.estimado strong').textContent).toBe('$108.31'); // 1200 a 12 meses al 15 %
    await p.pulsar('Siguiente');

    await p.llenar('fn', '1990-01-01');
    await p.llenar('ec', 'CASADO');
    await p.llenar('cel', '123');
    await p.pulsar('Siguiente');
    expect(error(p)).toContain('Celular de 10 dígitos');
    await p.llenar('cel', '0990000000');
    await p.pulsar('Siguiente');

    await p.pulsar('Siguiente');
    expect(error(p)).toContain('Elige la condición laboral.');
    await p.llenar('cond0', 'COMERCIANTE');
    await llenarNumeros(p, 24);
    await p.pulsar('Siguiente');

    await p.pulsar('Siguiente');
    expect(error(p)).toContain('Ingresa nombres y apellidos del cónyuge.');
    await p.llenar('cno', 'Juan');
    await p.llenar('cap', 'Prueba');
    await p.pulsar('Siguiente'); // → referencias
    await p.pulsar('Siguiente'); // → bienes
    await p.pulsar('Agregar');
    await p.pulsar('Agregar');
    await p.pulsar('Quitar');
    await p.pulsar('Siguiente'); // → situación patrimonial
    await p.pulsar('Siguiente');
    expect(error(p)).toContain('Registra al menos un ingreso mensual.');
    await llenarNumeros(p, 100);
    await p.pulsar('Siguiente'); // → declaraciones

    await p.pulsar('Registrar solicitud');
    expect(error(p)).toContain('origen lícito');
    Object.defineProperty(navigator, 'geolocation', {
      configurable: true,
      value: {
        getCurrentPosition: (ok: (p: unknown) => void) =>
          ok({ coords: { latitude: -3.99313131, longitude: -79.2 } }),
      },
    });
    await p.pulsar('Usar mi ubicación');
    expect(p.uno<HTMLInputElement>('[name=lat]').value).toBe('-3.993131');
    await p.llenar('lic', true);
    expect(p.uno('.texto-legal').textContent).toContain('Segundo párrafo de prueba.');
    expect(p.texto).toContain('Versión 2026.2');
    await p.llenar('aut', true);
    await p.pulsar('Registrar solicitud');
    // En la barra fija: debajo de ella el aviso queda tapado
    expect(p.uno('.pie .aviso-error').textContent).toContain('Falta un dato.');

    p.respuestas['POST /solicitudes'] = { idSolicitud: 77, numero: 'SC-77' };
    await p.pulsar('Registrar solicitud');
    const m = p.enviada('POST /solicitudes').cuerpo;
    expect(m).toMatchObject({ cedula: CEDULA, idProducto: 7, monto: 1200, plazoMeses: 12 });
    expect(m.conyuge.nombres).toBe('Juan');
    expect(m.bienes).toHaveLength(1);
    expect(m.declaraciones.declaraLicitud).toBe(true);
    expect(m.autorizacion).toEqual({
      acepta: true,
      actividadEconomica: '',
      versionTexto: '2026.2',
      huellaTexto: 'a'.repeat(64),
    });
    await p.reposo(50);
    expect(p.url).toBe('/solicitudes/77');
    expect(JSON.parse(sessionStorage.getItem(CLAVE) ?? '[]')).toEqual([]); // el borrador ya no hace falta
  });

  it('guarda solo un borrador, lo recupera y permite descartarlo', async () => {
    const p = await abrir();
    await llenarPaso1(p);
    await p.reposo(900);
    const [b] = JSON.parse(sessionStorage.getItem(CLAVE) ?? '[]');
    expect(p.url).toBe(`/solicitudes/nueva?borrador=${b.id}`);
    expect(b.m).toMatchObject({ cedula: CEDULA, monto: 1200 });
    expect(p.texto).toContain('Borrador guardado');

    await p.pulsar('Empezar otra solicitud');
    expect(p.texto).toContain('La solicitud de Luz Prueba quedó guardada');
    expect(p.uno<HTMLInputElement>('[name=monto]').value).toBe('');
    expect(p.texto).toContain('Consumo · $1,200.00 · 12 meses');

    await p.clic('.borradores .botones button:last-child');
    expect(p.uno<HTMLInputElement>('[name=monto]').value).toBe('1200');
    await p.pulsar('Empezar otra solicitud');
    await p.clic('.borradores .botones .btn-fantasma');
    await p.pulsar('No');
    await p.clic('.borradores .botones .btn-fantasma');
    await p.pulsar('Sí, descartar');
    expect(sessionStorage.getItem(CLAVE)).toBe('[]');
    expect(p.texto).toContain('Se descartó la solicitud de Luz Prueba.');
  });

  it('los borradores ilegibles se ignoran y los que no tienen socio se nombran por su cédula enmascarada', async () => {
    sessionStorage.setItem(CLAVE, '{mal');
    const p = await abrir({ 'GET /catalogos/productos': fallo(500) });
    expect(p.texto).toContain('El servidor respondió 500.');
    await p.llenar('cedula', CEDULA);
    await p.pulsar('Buscar');
    await p.ir('/panel');
    sessionStorage.setItem(
      CLAVE,
      JSON.stringify([
        {
          id: 'a',
          actualizado: Date.now() - 5 * 60000,
          paso: 1,
          visitado: 1,
          m: { cedula: CEDULA },
        },
        { id: 'b', actualizado: Date.now() - 3 * 3600000, paso: 2, visitado: 2, m: {} },
        { id: 'c', actualizado: Date.now() - 72 * 3600000, paso: 2, visitado: 2, m: {} },
      ]),
    );
    await p.ir('/solicitudes/nueva');
    const texto = p.uno('.borradores').textContent ?? '';
    expect(texto).toContain('Cédula •••• 0007');
    expect(texto).not.toContain(CEDULA);
    expect(texto).toContain('Socio sin buscar');
    expect(texto).toContain('hace 5 min');
    expect(texto).toContain('hace 3 h');
  });

  describe('autorización y contacto', () => {
    /** Abre el borrador en el último paso, con el socio ya buscado. */
    async function enPaso(paso: number, mas: Record<string, unknown> = {}) {
      const p = await abrir(mas);
      await llenarPaso1(p);
      await p.reposo(900);
      const [b] = JSON.parse(sessionStorage.getItem(CLAVE) ?? '[]');
      await p.ir('/panel');
      b.paso = b.visitado = paso;
      sessionStorage.setItem(CLAVE, JSON.stringify([b]));
      await p.ir(`/solicitudes/nueva?borrador=${b.id}`);
      return p;
    }
    const casilla = (p: Pantalla) => p.uno<HTMLInputElement>('[name=aut]');

    it('sin el texto no se puede registrar la autorización', async () => {
      const p = await enPaso(8, { 'GET /textos/AUTORIZACION': fallo(503) });
      expect(casilla(p).disabled).toBe(true);
      p.respuestas['GET /textos/AUTORIZACION'] = TEXTO;
      await p.pulsar('Volver a cargar el texto');
      expect(casilla(p).disabled).toBe(false);
      expect(p.texto).toContain('Autorizo la consulta de prueba.');
    });

    it('un borrador con la firma marcada la pierde si el texto no carga', async () => {
      const p = await enPaso(8);
      await p.llenar('aut', true);
      await p.reposo(900);
      const [b] = JSON.parse(sessionStorage.getItem(CLAVE) ?? '[]');
      await p.ir('/panel');
      p.respuestas['GET /textos/AUTORIZACION'] = fallo(503);
      await p.ir(`/solicitudes/nueva?borrador=${b.id}`);
      expect(casilla(p).checked).toBe(false);
    });

    it('sin firma no envía versión ni huella', async () => {
      const p = await enPaso(8, { 'POST /solicitudes': fallo(422, 'Falta un dato.') });
      await p.llenar('lic', true);
      await p.pulsar('Registrar solicitud');
      expect(p.enviada('POST /solicitudes').cuerpo.autorizacion.acepta).toBe(false);
      expect(p.enviada('POST /solicitudes').cuerpo.autorizacion.huellaTexto).toBeUndefined();
    });

    it('si el texto cambió, lo vuelve a mostrar y pide la firma otra vez', async () => {
      const p = await enPaso(8, {
        'POST /solicitudes': fallo(409, 'El texto cambió.', 'TEXTO_DESACTUALIZADO'),
      });
      await p.llenar('lic', true);
      await p.llenar('aut', true);
      p.respuestas['GET /textos/AUTORIZACION'] = { ...TEXTO, version: '2026.3' };
      await p.pulsar('Registrar solicitud');
      expect(p.texto).toContain('El texto cambió.');
      expect(p.texto).toContain('Versión 2026.3');
      expect(casilla(p).checked).toBe(false);
    });

    it('si el socio la revocó, explica que solo él puede firmarla', async () => {
      const p = await enPaso(8, {
        'POST /solicitudes': fallo(
          403,
          'El socio revocó su autorización.',
          'REVOCADA_POR_EL_SOCIO',
        ),
      });
      await p.llenar('lic', true);
      await p.llenar('aut', true);
      await p.pulsar('Registrar solicitud');
      expect(p.texto).toContain('El socio revocó su autorización.');
      expect(p.texto).toContain('El socio debe firmar primero en la app');
      expect(p.texto).not.toContain('Desmarca la autorización');
    });

    it('el contacto de un socio registrado no se cambia aquí', async () => {
      const p = await enPaso(2);
      expect(p.uno<HTMLInputElement>('[name=fn]').value).toBe('1990-01-01'); // ficha del core
      for (const campo of ['cel', 'mail'])
        expect(p.uno<HTMLInputElement>(`[name=${campo}]`).readOnly).toBe(true);
      expect(p.texto).toContain('se cambian con un código desde el expediente');
    });
  });

  describe('un socio a la vez', () => {
    const OTRA = '1100000015';
    const ficha = (idSocio: number, cedula: string, mas: Record<string, unknown> = {}) => ({
      core: { nombres: 'Luz', apellidos: `Socia ${idSocio}` },
      ficha: { idSocio, cedula, estadoCivil: 'CASADO', celular: '0990000000', ...mas },
    });
    const A = ficha(8, CEDULA, {
      correo: 'a@correo.example',
      callePrincipal: 'Bolívar',
      fechaNacimiento: '1990-01-01',
    });
    const B = ficha(9, OTRA, { celular: '0980000000' });
    const dos = (mas: Record<string, unknown> = {}) =>
      abrir({ [`GET /core/socios/${CEDULA}`]: A, [`GET /core/socios/${OTRA}`]: B, ...mas });
    const valor = (p: Pantalla, nombre: string) =>
      p.uno<HTMLInputElement>(`[name="${nombre}"], [id="${nombre}"]`).value;

    it('cambiar la cédula anula la búsqueda, vacía los datos del socio y conserva los del crédito', async () => {
      const p = await dos();
      await llenarPaso1(p);
      await p.pulsar('Siguiente');
      await p.pulsar('Siguiente');
      await p.llenar('cond0', 'COMERCIANTE');
      await llenarNumeros(p, 24);
      await p.pulsar('Siguiente');
      await p.llenar('cno', 'Juan');
      await p.pulsar('Crédito y socio');

      await p.llenar('cedula', OTRA);
      expect(p.raiz.querySelector('.socio-core')).toBeNull();
      expect(valor(p, 'monto')).toBe('1200');
      await p.pulsar('Siguiente');
      expect(error(p)).toContain('Busca al socio en el core');
      expect(p.uno('#paso-titulo').textContent).toContain('1 ·');

      await p.pulsar('Buscar');
      await p.pulsar('Siguiente');
      expect(valor(p, 'cel')).toBe('0980000000');
      for (const campo of ['fn', 'cp', 'mail']) expect(valor(p, campo)).toBe('');
      await p.llenar('fn', '1985-05-05');
      await p.pulsar('Siguiente');
      expect(valor(p, 'cond0')).toBe('');
      await p.llenar('cond0', 'COMERCIANTE');
      await llenarNumeros(p, 24);
      await p.pulsar('Siguiente');
      expect(valor(p, 'cno')).toBe('');
    });

    it('descarta la respuesta de una búsqueda si la cédula cambió mientras llegaba', async () => {
      const p = await dos();
      await p.llenar('cedula', CEDULA);
      p.boton('Buscar').click();
      const campo = p.uno<HTMLInputElement>('[name=cedula]');
      campo.value = OTRA;
      campo.dispatchEvent(new Event('input'));
      await p.reposo();
      expect(p.veces(`GET /core/socios/${CEDULA}`)).toBe(1);
      expect(p.raiz.querySelector('.socio-core')).toBeNull();
      expect(p.boton('Buscar').disabled).toBe(false);
      await p.pulsar('Siguiente');
      expect(error(p)).toContain('Busca al socio en el core');
    });

    it('envía el identificador del socio buscado', async () => {
      const p = await dos({ 'POST /solicitudes': fallo(422, 'Falta un dato.') });
      await llenarPaso1(p);
      await p.reposo(900);
      const [b] = JSON.parse(sessionStorage.getItem(CLAVE) ?? '[]');
      await p.ir('/panel');
      b.paso = b.visitado = 8;
      sessionStorage.setItem(CLAVE, JSON.stringify([b]));
      await p.ir(`/solicitudes/nueva?borrador=${b.id}`);
      await p.llenar('lic', true);
      await p.pulsar('Registrar solicitud');
      expect(p.enviada('POST /solicitudes').cuerpo).toMatchObject({ cedula: CEDULA, idSocio: 8 });
    });

    it('un borrador cuyo socio no corresponde a la cédula vuelve al paso 1 sin datos personales', async () => {
      const p = await dos();
      await llenarPaso1(p);
      await p.reposo(900);
      const [b] = JSON.parse(sessionStorage.getItem(CLAVE) ?? '[]');
      await p.ir('/panel');
      b.paso = b.visitado = 8;
      b.m.cedula = OTRA;
      sessionStorage.setItem(CLAVE, JSON.stringify([b]));
      await p.ir(`/solicitudes/nueva?borrador=${b.id}`);
      expect(p.uno('#paso-titulo').textContent).toContain('1 ·');
      expect(p.raiz.querySelector('.socio-core')).toBeNull();
      expect(valor(p, 'monto')).toBe('1200');
      await p.pulsar('Buscar');
      await p.pulsar('Siguiente');
      expect(valor(p, 'mail')).toBe('');
    });
  });
});

import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { Pantalla, fallo } from '../../pruebas/soporte';

const TOKEN = 'a'.repeat(43);
const LOGIN = {
  token: 'nuevo',
  expiraEn: 3600,
  usuario: { usuario: 'asesor', nombre: 'Ana Prueba', rol: 'ASESOR', agencia: 'Matriz' },
};
const PANEL = { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] };

beforeEach(() => {
  sessionStorage.clear();
  localStorage.clear();
});
afterEach(() => history.replaceState(null, '', '/'));

describe('acceso', () => {
  it('la portada es pública', async () => {
    const p = await Pantalla.abrir('/', null, {});
    expect(p.texto).toContain('Uso exclusivo del personal');
  });

  it('con la sesión abierta, la portada lleva al panel', async () => {
    const p = await Pantalla.abrir('/', 'ASESOR', { 'GET /panel': PANEL });
    expect(p.url).toBe('/panel');
    expect(p.texto).toContain('No hay solicitudes en espera');
    expect(p.texto).not.toContain('Alertas de cartera'); // la asesora no lee la cartera
  });

  it('cobranza ve la cartera y no abre expedientes ni la bandeja', async () => {
    const etapas = [
      { idEtapa: 1, nombre: 'Captación', enCurso: 4 },
      { idEtapa: 6, nombre: 'Cobranza', enCurso: 7 },
    ];
    const p = await Pantalla.abrir('/panel', 'COBRANZA', { 'GET /panel': { ...PANEL, etapas } });
    // Ve el total de cada etapa, pero solo la de cobranza enlaza al detalle
    expect(p.raiz.querySelector('.et-fija')?.textContent).toContain('Captación');
    expect(p.raiz.querySelectorAll('.etapas a').length).toBe(1);
    expect(p.texto).toContain('Sin alertas abiertas');
    expect(p.texto).not.toContain('Solicitudes en espera');
    const menu = [...p.raiz.querySelectorAll('nav a')].map((a) => a.textContent?.trim());
    expect(menu).toContain('Cartera y cobranza');
    expect(menu).toContain('Visitas de cobranza');
    expect(menu).not.toContain('Bandeja');
    await p.ir('/solicitudes/9');
    expect(p.url).toBe('/panel');
  });

  it('sin sesión (o con una vencida), las rutas internas llevan al ingreso', async () => {
    sessionStorage.setItem('pjl.web.sesion', JSON.stringify({ token: 'x', expira: 1 }));
    const p = await Pantalla.abrir('/panel', null, { 'GET /auth/demo': fallo(404) });
    expect(p.url).toBe('/ingreso');
    await p.ir('/comite');
    expect(p.url).toBe('/ingreso');
  });

  it('exige usuario y clave, muestra el error del servidor y entra con credenciales válidas', async () => {
    let valida = false;
    const p = await Pantalla.abrir('/ingreso?vencida=1', null, {
      'GET /auth/demo': fallo(404),
      'POST /auth/login': () => (valida ? LOGIN : fallo(401, 'Usuario o clave incorrectos.')),
      'GET /auth/yo': LOGIN.usuario,
      'GET /panel': PANEL,
    });
    expect(p.texto).toContain('Tu sesión terminó');
    await p.pulsar('Ingresar');
    expect(p.texto).toContain('Escribe tu usuario y tu clave.');
    expect(p.veces('POST /auth/login')).toBe(0);

    await p.llenar('usuario', 'asesor');
    await p.llenar('clave', 'secreta');
    await p.pulsar('Ingresar');
    expect(p.texto).toContain('Usuario o clave incorrectos.');

    valida = true;
    await p.pulsar('Ingresar');
    expect(p.enviada('POST /auth/login').cuerpo).toEqual({
      usuario: 'asesor',
      clave: 'secreta',
      app: 'web',
    });
    await p.reposo(1500);
    expect(p.url).toBe('/cargando');
    expect(p.texto).toContain('Ir al panel');
    expect(p.enviada('GET /auth/yo').autorizacion).toBe('Bearer nuevo');

    await p.pulsar('Cambiar de usuario');
    expect(p.url).toBe('/ingreso');
    expect(sessionStorage.getItem('pjl.web.sesion')).toBeNull();
  });

  it('las cuentas de demostración, si el servidor las ofrece, ingresan con un clic', async () => {
    const p = await Pantalla.abrir('/ingreso?cuenta=ana', null, {
      'GET /auth/demo': {
        clave: 'Demo.1',
        personal: [{ usuario: 'rvega', nombreCompleto: 'R. Vega', rol: 'RIESGO', agencia: 'M' }],
      },
      'POST /auth/login': fallo(0),
    });
    expect(p.uno<HTMLInputElement>('#usuario').value).toBe('ana');
    await p.pulsar('R. Vega');
    expect(p.enviada('POST /auth/login').cuerpo).toMatchObject({ usuario: 'rvega' });
    expect(p.texto).toContain('No hay conexión con el servidor');
  });

  it('la carga avisa si algo falla y vuelve al ingreso si la sesión venció', async () => {
    const p = await Pantalla.abrir('/cargando', 'ASESOR', {
      'GET /auth/yo': {},
      'GET /panel': fallo(500),
      'GET /auth/demo': fallo(404),
    });
    await p.reposo(1500);
    expect(p.texto).toContain('Parte de la información no cargó');

    p.respuestas['GET /auth/yo'] = fallo(401);
    await p.ir('/recuperar');
    await p.ir('/cargando');
    await p.reposo(50);
    expect(p.url).toBe('/ingreso?vencida=1');
  });
});

describe('recuperación de la clave', () => {
  it('pide el usuario y no revela si existe', async () => {
    const p = await Pantalla.abrir('/recuperar', null, {
      'GET /auth/demo': { buzon: 'http://localhost:8025' },
      'POST /auth/recuperar': { minutos: 30 },
    });
    await p.pulsar('Enviar enlace');
    expect(p.texto).toContain('Escribe tu usuario.');
    await p.llenar('usuario', ' ana ');
    await p.pulsar('Enviar enlace');
    expect(p.enviada('POST /auth/recuperar').cuerpo).toEqual({ usuario: 'ana' });
    expect(p.texto).toContain('Si el usuario ana existe');
    expect(p.texto).toContain('buzón de desarrollo');
    await p.pulsar('pide otro enlace');
    p.respuestas['POST /auth/recuperar'] = fallo(429, 'Demasiados intentos.');
    await p.pulsar('Enviar enlace');
    expect(p.texto).toContain('Demasiados intentos.');
  });

  it('un enlace mal formado no llega al servidor', async () => {
    const p = await Pantalla.abrir('/restablecer', null, {});
    expect(p.texto).toContain('El enlace ya no sirve');
    expect(p.peticiones).toEqual([]);
  });

  it.each([{ valido: false }, fallo(500)])(
    'un enlace vencido o un error del servidor se muestran como enlace inválido',
    async (respuesta) => {
      history.replaceState(null, '', `/#token=${TOKEN}`);
      const p = await Pantalla.abrir('/restablecer', null, {
        'POST /auth/recuperar/verificar': respuesta,
      });
      expect(p.enviada('POST /auth/recuperar/verificar').cuerpo).toEqual({ token: TOKEN });
      expect(p.texto).toContain('El enlace ya no sirve');
      expect(location.hash).toBe(''); // el token no queda en la barra de direcciones
    },
  );

  it('exige las reglas de la clave y la cambia', async () => {
    history.replaceState(null, '', `/#token=${TOKEN}`);
    const p = await Pantalla.abrir('/restablecer', null, {
      'POST /auth/recuperar/verificar': { valido: true, nombre: 'Ana', usuario: 'ana' },
      'POST /auth/recuperar/restablecer': fallo(422, 'La clave ya se usó antes.'),
    });
    expect(p.texto).toContain('Hola, Ana.');
    for (const [clave, regla] of [
      ['corta1', 'al menos 10 caracteres'],
      ['solo-letras-largas', 'letras y números'],
      ['ana-lorente-2026', 'sin tu usuario'],
      ['Lorente-Segura-2026', 'las dos claves coinciden'],
    ]) {
      await p.llenar('clave', clave);
      await p.pulsar('Guardar nueva clave');
      expect(p.uno('[role=alert]').textContent).toContain(regla);
    }
    expect(p.veces('POST /auth/recuperar/restablecer')).toBe(0);

    await p.pulsar('Mostrar clave');
    expect(p.uno<HTMLInputElement>('#clave').type).toBe('text');
    await p.llenar('repetir', 'Lorente-Segura-2026');
    await p.pulsar('Guardar nueva clave');
    expect(p.texto).toContain('La clave ya se usó antes.');

    p.respuestas['POST /auth/recuperar/restablecer'] = {};
    await p.pulsar('Guardar nueva clave');
    expect(p.enviada('POST /auth/recuperar/restablecer').cuerpo).toEqual({
      token: TOKEN,
      clave: 'Lorente-Segura-2026',
    });
    expect(p.texto).toContain('Tu clave se cambió');
  });

  it('si el enlace vence mientras se escribe, pide otro', async () => {
    history.replaceState(null, '', `/#token=${TOKEN}`);
    const p = await Pantalla.abrir('/restablecer', null, {
      'POST /auth/recuperar/verificar': { valido: true },
      'POST /auth/recuperar/restablecer': fallo(410),
    });
    await p.llenar('clave', 'Lorente-Segura-2026');
    await p.llenar('repetir', 'Lorente-Segura-2026');
    await p.pulsar('Guardar nueva clave');
    expect(p.texto).toContain('El enlace ya no sirve');
  });
});

describe('marco de la aplicación', () => {
  it('muestra el menú según el rol, recuerda el riel plegado y cierra la sesión', async () => {
    const p = await Pantalla.abrir('/panel', 'ASESOR', {
      'GET /panel': PANEL,
      'GET /auth/demo': fallo(404),
    });
    const menu = () => [...p.raiz.querySelectorAll('nav a')].map((a) => a.textContent?.trim());
    expect(menu()).toContain('Nueva solicitud');
    expect(menu()).not.toContain('Provisiones');
    expect(p.uno('.avatar').textContent).toBe('AP');

    await p.pulsar('Ocultar menú');
    expect(localStorage.getItem('pjl.web.riel-plegado')).toBe('1');
    await p.pulsar('Abrir menú');
    await p.clic('.velo');
    expect(p.raiz.querySelector('.velo')).toBeNull();

    await p.ir('/provisiones'); // ruta de otro rol: la guarda lo devuelve al panel
    expect(p.url).toBe('/panel');

    sessionStorage.setItem('pjl.web.borradores.asesor', '[]');
    await p.pulsar('Cerrar sesión');
    expect(p.url).toBe('/ingreso');
    expect(sessionStorage.getItem('pjl.web.sesion')).toBeNull();
    expect(sessionStorage.getItem('pjl.web.borradores.asesor')).toBeNull();
  });
});

describe('cambio de clave', () => {
  const POST = 'POST /auth/clave';

  it('si el ingreso lo exige, todas las rutas llevan a cambiarla y luego se ingresa de nuevo', async () => {
    const p = await Pantalla.abrir('/ingreso', null, {
      'GET /auth/demo': fallo(404),
      'POST /auth/login': { ...LOGIN, debeCambiarClave: true },
      'POST /auth/salir': {},
      [POST]: fallo(422, 'La clave actual no es correcta.'),
    });
    await p.llenar('usuario', 'asesor');
    await p.llenar('clave', 'secreta');
    await p.pulsar('Ingresar');
    await p.reposo(50);
    expect(p.url).toBe('/cambiar-clave');
    for (const ruta of ['/panel', '/tarifario', '/cargando', '/solicitudes/9', '/']) {
      await p.ir(ruta);
      expect(p.url).toBe('/cambiar-clave');
    }

    await p.llenar('claveActual', 'secreta');
    await p.llenar('claveNueva', 'corta1');
    await p.llenar('repetir', 'corta1');
    await p.pulsar('Guardar nueva clave');
    expect(p.uno('[role=alert]').textContent).toContain('al menos 10 caracteres');
    expect(p.veces(POST)).toBe(0);

    await p.llenar('claveNueva', 'Lorente-Segura-2026');
    await p.llenar('repetir', 'Lorente-Segura-2026');
    await p.pulsar('Guardar nueva clave');
    expect(p.texto).toContain('La clave actual no es correcta.');

    p.respuestas[POST] = { token: 'nuevo', expiraEn: 900 };
    await p.pulsar('Guardar nueva clave');
    expect(p.enviada(POST).cuerpo).toEqual({
      claveActual: 'secreta',
      claveNueva: 'Lorente-Segura-2026',
    });
    expect(p.url).toBe('/ingreso?cambiada=1&cuenta=asesor');
    expect(p.texto).toContain('Tu clave se cambió');
    expect(sessionStorage.getItem('pjl.web.sesion')).toBeNull();
    expect(p.veces('POST /auth/salir')).toBe(1);
    expect(p.enviada('POST /auth/salir').autorizacion).toBe('Bearer nuevo');
  });

  it('una clave que vence con la sesión abierta lleva a cambiarla', async () => {
    const p = await Pantalla.abrir('/panel', 'ASESOR', {
      'GET /panel': fallo(403, 'Tu clave venció.', 'CLAVE_VENCIDA'),
    });
    await p.reposo(50);
    expect(p.url).toBe('/cambiar-clave');
    await p.ir('/panel');
    expect(p.url).toBe('/cambiar-clave');
  });

  it('se puede cambiar por voluntad propia desde el menú', async () => {
    const p = await Pantalla.abrir('/panel', 'ASESOR', { 'GET /panel': PANEL });
    await p.clic('a[href="/cambiar-clave"]');
    expect(p.url).toBe('/cambiar-clave');
    expect(p.texto).toContain('Volver al panel');
  });

  it('tras entrar muestra cuándo fue el ingreso anterior', async () => {
    const p = await Pantalla.abrir('/cargando', 'ASESOR', {
      'GET /auth/yo': { ingresoAnterior: '2026-12-30T10:15:00' },
      'GET /panel': PANEL,
    });
    await p.reposo(1500);
    expect(p.texto).toContain('Tu ingreso anterior fue el 30');
  });
});

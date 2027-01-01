/**
 * Vida de la sesión en el teléfono, con las mismas reglas que app-socio: se cierra tras dos minutos sin uso y, mientras
 * la persona usa la app, el token se renueva pasada la mitad de su vida. Compara horas y no temporizadores, porque el
 * sistema los detiene con la app en segundo plano. La hora de vencimiento se guarda en memoria: leer el llavero en cada
 * revisión podría pedir la huella. El ingreso espera a que termine el cierre anterior, porque salir cierra en el servidor
 * todas las sesiones de la cuenta.
 */
import type { AlmacenSesion } from './almacen.ts';
import type { Llamar } from './clienteApi.ts';
import { cerrarSesion, iniciarSesion, type UsuarioSocio } from './sesion.ts';

export const INACTIVIDAD_MS = 2 * 60_000;
const REINTENTO_MS = 10_000;
/** Si el token nuevo casi no vence más tarde que el anterior, la sesión llegó a su duración máxima. */
const AVANCE_MINIMO_MS = 30_000;

export type MotivoCierre = 'salir' | 'inactiva' | 'vencida' | 'clave';

interface Sesion {
  emitida: number;
  expira: number;
  renovable: boolean;
}

export function crearGuardia(o: {
  llamar: Llamar;
  almacen: AlmacenSesion;
  alCerrar: (motivo: MotivoCierre) => void;
  ahora?: () => number;
}) {
  const ahora = o.ahora ?? Date.now;
  let sesion: Sesion | null = null;
  let ultimoUso = 0;
  let ultimoIntento = 0;

  let cierre: Promise<void> = Promise.resolve();
  let ingreso: Promise<{ socio: UsuarioSocio; expiraEn: number }> | null = null;
  let renovando: Sesion | null = null;

  const inactiva = () => ahora() - ultimoUso >= INACTIVIDAD_MS;

  function cerrar(motivo: MotivoCierre): Promise<void> {
    if (!sesion) return cierre;
    sesion = null; // primero: una renovación en curso ya no puede dejar su token
    o.alCerrar(motivo);
    const hecho = motivo === 'vencida' ? o.almacen.borrarToken() : cerrarSesion(o.llamar, o.almacen);
    cierre = hecho.catch(() => undefined); // si el llavero no borra, el almacén ya no entrega ese token
    return cierre;
  }

  async function renovar(actual: Sesion): Promise<void> {
    ultimoIntento = ahora();
    renovando = actual;
    try {
      const { datos } = await o.llamar<{ token: string; expiraEn: number }>('POST /auth/renovar');
      if (sesion !== actual) return;
      const emitida = ahora();
      const expira = emitida + datos.expiraEn * 1000;
      o.almacen.renovarToken(datos.token, datos.expiraEn);
      sesion = { emitida, expira, renovable: expira - actual.expira > AVANCE_MINIMO_MS };
    } catch {
      /* se reintenta; si la sesión ya no vale, el cliente avisa */
    } finally {
      if (renovando === actual) renovando = null;
    }
  }

  function iniciar(expiraEnSeg: number): void {
    ultimoUso = ahora();
    ultimoIntento = 0;
    sesion = { emitida: ultimoUso, expira: ultimoUso + expiraEnSeg * 1000, renovable: true };
  }

  async function revisar(): Promise<void> {
    const s = sesion;
    if (!s) return cierre;
    if (ahora() >= s.expira) return cerrar('vencida');
    if (inactiva()) {
      // Un pago o un envío ya hecho se deja terminar: su resultado decide si hay que repetirlo
      if (o.llamar.enviosEnCurso() > 0) return;
      return cerrar('inactiva');
    }
    const pasoLaMitad = s.expira - ahora() < (s.expira - s.emitida) / 2;
    if (s.renovable && renovando !== s && pasoLaMitad && ultimoUso > s.emitida && ahora() - ultimoIntento > REINTENTO_MS) {
      await renovar(s);
    }
  }

  return {
    /** Ingreso completo. Un segundo toque mientras tanto se une al que está en curso. */
    ingresar(usuario: string, clave: string): Promise<{ socio: UsuarioSocio; expiraEn: number }> {
      ingreso ??= cierre
        .then(async () => {
          const r = await iniciarSesion(o.llamar, o.almacen, usuario, clave);
          iniciar(r.expiraEn);
          return r;
        })
        .finally(() => {
          ingreso = null;
        });
      return ingreso;
    },
    /** Ingreso correcto: el token ya está en el almacén. */
    iniciar,
    /** Un toque de la persona. Con el plazo cumplido devuelve false, para que no llegue al control, y cierra. */
    usar(): boolean {
      if (!sesion) return false;
      if (inactiva() || ahora() >= sesion.expira) {
        void revisar();
        return false;
      }
      ultimoUso = ahora();
      return true;
    },
    revisar,
    /** Cambio de estado de la app: solo al volver al frente se revisa. */
    async alCambiarApp(estado: string): Promise<void> {
      if (estado === 'active') await revisar();
    },
    salir: () => cerrar('salir'),
    /** core-api respondió 401: la sesión ya no vale. */
    vencida(): void {
      void cerrar('vencida');
    },
    /** core-api respondió 403 CLAVE_VENCIDA: esta sesión ya no sirve para operar. */
    claveVencida(): void {
      void cerrar('clave');
    },
  };
}

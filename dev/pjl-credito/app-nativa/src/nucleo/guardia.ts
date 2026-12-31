/**
 * Vida de la sesión en el teléfono, con las mismas reglas que app-socio: se cierra tras dos minutos sin uso y, mientras
 * la persona usa la app, el token se renueva pasada la mitad de su vida. Compara horas y no temporizadores, porque el
 * sistema los detiene con la app en segundo plano. La hora de vencimiento se guarda en memoria: leer el llavero en cada
 * revisión podría pedir la huella.
 */
import type { AlmacenSeguro } from '../../../shared/contracts/src/movil-nativa.ts';
import type { Llamar } from './clienteApi.ts';
import { cerrarSesion } from './sesion.ts';

export const INACTIVIDAD_MS = 2 * 60_000;
const REINTENTO_MS = 10_000;
/** Si el token nuevo casi no vence más tarde que el anterior, la sesión llegó a su duración máxima. */
const AVANCE_MINIMO_MS = 30_000;

export type MotivoCierre = 'salir' | 'inactiva' | 'vencida';

interface Sesion {
  emitida: number;
  expira: number;
  renovable: boolean;
}

export function crearGuardia(o: {
  llamar: Llamar;
  almacen: AlmacenSeguro;
  alCerrar: (motivo: MotivoCierre) => void;
  ahora?: () => number;
}) {
  const ahora = o.ahora ?? Date.now;
  let sesion: Sesion | null = null;
  let ultimoUso = 0;
  let ultimoIntento = 0;

  const inactiva = () => ahora() - ultimoUso >= INACTIVIDAD_MS;

  async function cerrar(motivo: MotivoCierre): Promise<void> {
    if (!sesion) return;
    sesion = null; // primero: una renovación en curso ya no puede guardar su token
    o.alCerrar(motivo);
    if (motivo === 'vencida') await o.almacen.borrarToken();
    else await cerrarSesion(o.llamar, o.almacen);
  }

  async function renovar(actual: Sesion): Promise<void> {
    ultimoIntento = ahora();
    try {
      const { datos } = await o.llamar<{ token: string; expiraEn: number }>('POST /auth/renovar');
      if (sesion !== actual) return;
      const emitida = ahora();
      const expira = emitida + datos.expiraEn * 1000;
      const nueva: Sesion = { emitida, expira, renovable: expira - actual.expira > AVANCE_MINIMO_MS };
      await o.almacen.guardarToken(datos.token, datos.expiraEn);
      if (sesion === actual) sesion = nueva;
      else await o.almacen.borrarToken(); // se cerró mientras se guardaba
    } catch {
      /* se reintenta; si la sesión ya no vale, el cliente avisa por alVencerSesion */
    }
  }

  return {
    /** Ingreso correcto: el token ya está en el almacén. */
    iniciar(expiraEnSeg: number): void {
      ultimoUso = ahora();
      ultimoIntento = 0;
      sesion = { emitida: ultimoUso, expira: ultimoUso + expiraEnSeg * 1000, renovable: true };
    },
    /** Un toque de la persona. Con el plazo ya cumplido no revive la sesión: la cierra la próxima revisión. */
    usar(): void {
      if (sesion && !inactiva()) ultimoUso = ahora();
    },
    async revisar(): Promise<void> {
      const s = sesion;
      if (!s) return;
      if (inactiva()) return cerrar('inactiva');
      if (ahora() >= s.expira) return cerrar('vencida');
      const pasoLaMitad = s.expira - ahora() < (s.expira - s.emitida) / 2;
      if (s.renovable && pasoLaMitad && ultimoUso > s.emitida && ahora() - ultimoIntento > REINTENTO_MS) await renovar(s);
    },
    salir: () => cerrar('salir'),
    /** core-api respondió 401: la sesión ya no vale. */
    vencida(): void {
      void cerrar('vencida');
    },
  };
}

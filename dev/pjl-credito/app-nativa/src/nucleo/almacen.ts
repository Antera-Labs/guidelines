/**
 * Almacén de la sesión sobre un llavero seguro (Android Keystore / iOS Keychain). La caducidad se guarda con el
 * token y se comprueba al leer: un JWT vencido se borra y nunca se entrega.
 * Con la sesión abierta el token también está en memoria, para que usarlo, renovarlo o cerrar la sesión no pida la
 * huella; al cerrar se borra de los dos sitios.
 */
import type { AlmacenSeguro } from '../../../shared/contracts/src/movil-nativa.ts';

export interface Llavero {
  guardar(valor: string): Promise<void>;
  leer(): Promise<string | null>;
  borrar(): Promise<void>;
}

const JWT = /^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/;

export interface AlmacenSesion extends AlmacenSeguro {
  /** Token renovado de la sesión abierta: queda solo en memoria, porque escribir en el llavero puede pedir la huella. */
  renovarToken(token: string, expiraEnSeg: number): void;
}

export function crearAlmacen(llavero: Llavero, ahora: () => number = Date.now): AlmacenSesion {
  let abierta: { token: string; expira: number } | null = null;
  /** El llavero no pudo borrar: lo que quedó allí ya no se entrega. */
  let sinBorrar = false;

  function sesionDe(token: string, expiraEnSeg: number) {
    if (!JWT.test(token)) throw new Error('El token no tiene formato JWT.');
    if (!(expiraEnSeg > 0)) throw new Error('Caducidad inválida.');
    return { token, expira: ahora() + expiraEnSeg * 1000 };
  }

  async function borrarToken(): Promise<void> {
    abierta = null;
    sinBorrar = true;
    await llavero.borrar();
    sinBorrar = false;
  }

  return {
    requiereAutenticacionLocal: true,
    async guardarToken(token, expiraEnSeg) {
      const s = sesionDe(token, expiraEnSeg);
      await llavero.guardar(JSON.stringify(s));
      abierta = s;
      sinBorrar = false;
    },
    renovarToken(token, expiraEnSeg) {
      abierta = sesionDe(token, expiraEnSeg);
    },
    async leerToken() {
      if (abierta) {
        if (abierta.expira > ahora()) return abierta.token;
        await borrarToken();
        return null;
      }
      if (sinBorrar) return null;
      const crudo = await llavero.leer();
      if (!crudo) return null;
      try {
        const s = JSON.parse(crudo) as { token?: unknown; expira?: unknown };
        if (typeof s.token === 'string' && typeof s.expira === 'number' && s.expira > ahora()) return s.token;
      } catch {
        /* contenido corrupto: se borra */
      }
      await borrarToken();
      return null;
    },
    borrarToken,
  };
}

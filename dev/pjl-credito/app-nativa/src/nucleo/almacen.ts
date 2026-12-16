/**
 * Almacén de la sesión sobre un llavero seguro (Android Keystore / iOS Keychain). La caducidad se guarda con el
 * token y se comprueba al leer: un JWT vencido se borra y nunca se entrega.
 */
import type { AlmacenSeguro } from '../../../shared/contracts/src/movil-nativa.ts';

export interface Llavero {
  guardar(valor: string): Promise<void>;
  leer(): Promise<string | null>;
  borrar(): Promise<void>;
}

const JWT = /^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/;

export function crearAlmacen(llavero: Llavero, ahora: () => number = Date.now): AlmacenSeguro {
  return {
    requiereAutenticacionLocal: true,
    async guardarToken(token, expiraEnSeg) {
      if (!JWT.test(token)) throw new Error('El token no tiene formato JWT.');
      if (!(expiraEnSeg > 0)) throw new Error('Caducidad inválida.');
      await llavero.guardar(JSON.stringify({ token, expira: ahora() + expiraEnSeg * 1000 }));
    },
    async leerToken() {
      const crudo = await llavero.leer();
      if (!crudo) return null;
      try {
        const s = JSON.parse(crudo) as { token?: unknown; expira?: unknown };
        if (typeof s.token === 'string' && typeof s.expira === 'number' && s.expira > ahora()) return s.token;
      } catch {
        /* contenido corrupto: se borra */
      }
      await llavero.borrar();
      return null;
    },
    async borrarToken() {
      await llavero.borrar();
    },
  };
}

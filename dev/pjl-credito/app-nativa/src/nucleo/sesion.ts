/** Inicio y cierre de sesión del socio en la app nativa: el JWT solo vive en el almacén seguro del dispositivo. */
import type { Login } from '../../../shared/contracts/src/index.ts';
import type { AlmacenSeguro } from '../../../shared/contracts/src/movil-nativa.ts';
import { ErrorApi, type Llamar } from './clienteApi.ts';

export interface UsuarioSocio {
  usuario: string;
  nombre: string;
  rol: 'SOCIO';
  agencia: string;
  idSocio: number;
}
interface RespuestaLogin {
  token: string;
  expiraEn: number;
  usuario: { usuario: string; nombre: string; rol: string; agencia: string; idSocio?: number };
}

export async function iniciarSesion(
  llamar: Llamar,
  almacen: AlmacenSeguro,
  usuario: string,
  clave: string,
): Promise<{ socio: UsuarioSocio; expiraEn: number }> {
  const cuerpo: Login = { usuario, clave, app: 'movil' };
  const { datos } = await llamar<RespuestaLogin>('POST /auth/login', {}, cuerpo);
  // La app del socio no acepta cuentas del personal aunque core-api las autentique.
  if (datos.usuario.rol !== 'SOCIO' || typeof datos.usuario.idSocio !== 'number') {
    throw new ErrorApi('Esta app es solo para socios.', 403, 'ROL_NO_SOCIO');
  }
  if (!(datos.expiraEn > 0)) throw new ErrorApi('Respuesta de sesión inválida.', 502);
  await almacen.guardarToken(datos.token, datos.expiraEn);
  return { socio: { ...datos.usuario, rol: 'SOCIO', idSocio: datos.usuario.idSocio }, expiraEn: datos.expiraEn };
}

/** Revoca la sesión en core-api y borra el token. Sin red también se borra: el token vence solo a los pocos minutos. */
export async function cerrarSesion(llamar: Llamar, almacen: AlmacenSeguro): Promise<void> {
  try {
    await llamar('POST /auth/salir');
  } catch {
    /* sin respuesta del servidor: igual se cierra en el dispositivo */
  }
  await almacen.borrarToken();
}

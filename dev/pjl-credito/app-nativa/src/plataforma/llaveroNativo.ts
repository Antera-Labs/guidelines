/**
 * Llavero del dispositivo con react-native-keychain: clave no exportable en hardware (Keystore/Secure Enclave),
 * solo en este dispositivo y con biometría o PIN para leer. Nunca AsyncStorage para el JWT.
 */
import * as Keychain from 'react-native-keychain';
import type { Llavero } from '../nucleo/almacen.ts';

const SERVICIO = 'ec.coop.pjl.socio.sesion';
const OPCIONES = {
  service: SERVICIO,
  accessible: Keychain.ACCESSIBLE.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
  accessControl: Keychain.ACCESS_CONTROL.BIOMETRY_ANY_OR_DEVICE_PASSCODE,
  securityLevel: Keychain.SECURITY_LEVEL.SECURE_HARDWARE,
  authenticationPrompt: { title: 'Desbloquea tu sesión de la cooperativa' },
};

export const llaveroNativo: Llavero = {
  async guardar(valor) {
    const r = await Keychain.setGenericPassword('sesion', valor, OPCIONES);
    if (!r) throw new Error('El dispositivo no ofrece almacenamiento seguro.');
  },
  async leer() {
    const r = await Keychain.getGenericPassword(OPCIONES);
    return r ? r.password : null;
  },
  async borrar() {
    await Keychain.resetGenericPassword({ service: SERVICIO });
  },
};

/** Activa la fijación SPKI en la capa nativa antes de la primera petición; sin ella la app no se conecta. */
import {
  addSslPinningErrorListener,
  initializeSslPinning,
  isSslPinningAvailable,
} from 'react-native-ssl-public-key-pinning';
import { opcionesBiblioteca, type ConfigFijacion } from '../nucleo/fijacion.ts';

export async function activarFijacion(cfg: ConfigFijacion, alFallar: (servidor: string) => void): Promise<void> {
  if (!isSslPinningAvailable()) throw new Error('La fijación de certificados no está disponible en este binario.');
  await initializeSslPinning(opcionesBiblioteca(cfg));
  addSslPinningErrorListener((e) => alFallar(e.serverHostname));
}

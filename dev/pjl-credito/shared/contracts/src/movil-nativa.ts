/**
 * [Objetivo] Contratos de la app nativa React Native del socio (SAD v2.1.0 §6 y §12.3).
 *
 * El prototipo entrega la PWA React 19 (app-socio). La app nativa NO se compila ni se publica aquí:
 * estas interfaces fijan lo que una implementación nativa debe cumplir para reemplazar a la PWA sin
 * cambiar core-api. Ninguna se implementa con datos ni claves reales.
 */

/** Almacén seguro del dispositivo: Android Keystore / iOS Keychain (nunca AsyncStorage para el JWT). */
export interface AlmacenSeguro {
  /** Guarda el JWT RS256 de la sesión cifrado con una clave no exportable del hardware. */
  guardarToken(token: string, expiraEnSeg: number): Promise<void>;
  leerToken(): Promise<string | null>;
  borrarToken(): Promise<void>;
  /** Exige biometría o PIN del dispositivo para leer el token (desbloqueo local; no es biometría de originación). */
  requiereAutenticacionLocal: boolean;
}

/** Fijación de certificados (Certificate Pinning) contra el Ingress pjl-ingress. */
export interface FijacionCertificados {
  /** Dominios fijados: el de la app del socio y la API. */
  dominios: readonly ['socio.pjl-credito.coop'];
  /** Huellas SHA-256 de la clave pública (SPKI), en Base64. Al menos dos: la vigente y la de respaldo. */
  huellasSpkiSha256: readonly [string, string, ...string[]];
  /** TLS mínimo aceptado: el Ingress solo ofrece TLS 1.3. */
  tlsMinimo: 'TLSv1.3';
  /** Fecha (ISO) en que caduca la fijación; antes debe publicarse una versión con las huellas nuevas. */
  caduca: string;
}

/** Controles de integridad del dispositivo que la app nativa debe aplicar antes de operar. */
export interface ControlesDispositivo {
  bloquearDispositivoRooteadoOJailbreak: boolean;
  bloquearCapturasEnPantallasSensibles: boolean;
  /** Atestación del dispositivo (Play Integrity / App Attest) enviada a core-api en el login [Objetivo]. */
  atestacion: 'PLAY_INTEGRITY' | 'APP_ATTEST' | 'NINGUNA';
}

/** Configuración que la app nativa recibe por compilación (sin secretos: las claves nunca van en el binario). */
export interface ConfiguracionMovilNativa {
  apiBase: 'https://socio.pjl-credito.coop/api/v1';
  almacen: AlmacenSeguro;
  fijacion: FijacionCertificados;
  dispositivo: ControlesDispositivo;
}

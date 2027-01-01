/** Textos legales de prueba, como los entrega GET /textos/{tipo}. */
export const TEXTO = {
  tipo: 'AUTORIZACION',
  version: '2026.2',
  contenido: 'Autorizo la consulta de prueba.\n\nSegundo párrafo de prueba.',
  huella: 'a'.repeat(64),
  publicado: '2026-12-20',
};
export const NUEVO = {
  ...TEXTO,
  version: '2026.3',
  contenido: 'Texto más reciente.',
  huella: 'b'.repeat(64),
};
export const AVISO = {
  ...TEXTO,
  tipo: 'AVISO',
  contenido: 'Usamos tus datos para evaluar tu crédito.\n\nPuedes ejercer tus derechos.',
};
/** Lo que envía la app al firmar un texto. */
export const firma = (t = TEXTO) => ({
  acepta: true,
  versionTexto: t.version,
  huellaTexto: t.huella,
});

// Si falta config/fijacion.json (no se versiona), copia la plantilla: sin huellas reales la app arranca bloqueada.
import { copyFileSync, existsSync } from 'node:fs';
const destino = new URL('../config/fijacion.json', import.meta.url);
if (!existsSync(destino)) copyFileSync(new URL('../config/fijacion.ejemplo.json', import.meta.url), destino);

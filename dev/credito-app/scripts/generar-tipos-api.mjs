import { createHash } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';

const raiz = fileURLToPath(new URL('../', import.meta.url));
const contrato = join(raiz, 'docs/openapi.json');
const json = readFileSync(contrato, 'utf8').replaceAll('\r\n', '\n');
const hash = createHash('sha256').update(json).digest('hex');
const temporal = mkdtempSync(join(tmpdir(), 'credito-openapi-'));
try {
  const salida = join(temporal, 'openapi.ts');
  const args = ['--yes', 'openapi-typescript@7.13.0', contrato, '-o', salida];
  if (process.platform === 'win32') {
    execFileSync('cmd.exe', ['/d', '/c', 'npx.cmd', ...args], { stdio: 'inherit' });
  } else {
    execFileSync('npx', args, { stdio: 'inherit' });
  }
  const tipos = `// OpenAPI SHA-256: ${hash}\n${readFileSync(salida, 'utf8')}`;
  for (const archivo of [
    'src/UIs/web/src/app/nucleo/openapi.generated.ts',
    'src/UIs/movil/src/openapi.generated.ts',
  ]) writeFileSync(join(raiz, archivo), tipos);
} finally {
  rmSync(temporal, { recursive: true, force: true });
}

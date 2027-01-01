'use strict';

// Utilidades de las *.test.js que ejecutan los scripts de shell y los bloques
// run: de los workflows en carpetas desechables.

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const RAIZ = path.resolve(__dirname, '..', '..');

function carpeta(archivos = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pipeline-'));
  escribir(dir, archivos);
  return dir;
}

function escribir(dir, archivos) {
  for (const [ruta, texto] of Object.entries(archivos)) {
    fs.mkdirSync(path.dirname(path.join(dir, ruta)), { recursive: true });
    fs.writeFileSync(path.join(dir, ruta), texto);
  }
}

function git(dir, ...args) {
  const identidad = ['-c', 'user.name=prueba', '-c', 'user.email=prueba@example.com', '-c', 'core.autocrlf=false'];
  const r = spawnSync('git', [...identidad, ...args], { cwd: dir, encoding: 'utf8' });
  if (r.status !== 0) throw new Error(`git ${args.join(' ')}: ${r.stderr}`);
  return r.stdout;
}

// Repo con un commit de `archivos`.
function repo(archivos = {}) {
  const dir = carpeta(archivos);
  git(dir, 'init', '--quiet', '--initial-branch=main');
  confirmar(dir);
  return dir;
}

function confirmar(dir, archivos = {}) {
  escribir(dir, archivos);
  git(dir, 'add', '--all');
  git(dir, 'commit', '--quiet', '--allow-empty', '-m', 'cambio');
  return git(dir, 'rev-parse', 'HEAD').trim();
}

// `salidas` es el contenido de $GITHUB_OUTPUT como objeto.
function bash(args, { cwd, env = {} }) {
  const temporal = carpeta({ salida: '', resumen: '' });
  const r = spawnSync('bash', args, {
    cwd,
    encoding: 'utf8',
    env: { ...process.env, GITHUB_OUTPUT: `${temporal}/salida`, GITHUB_STEP_SUMMARY: `${temporal}/resumen`, RUNNER_TEMP: temporal, ...env },
  });
  const lineas = fs.readFileSync(`${temporal}/salida`, 'utf8').split('\n').filter(Boolean);
  const salidas = Object.fromEntries(lineas.map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]));
  return { codigo: r.status, texto: `${r.stdout}${r.stderr}`, salidas };
}

// Texto del bloque `run: |` del paso llamado `nombre`.
function pasoRun(workflow, nombre) {
  const lineas = fs.readFileSync(path.join(RAIZ, '.github', 'workflows', workflow), 'utf8').split(/\r?\n/);
  const paso = lineas.findIndex((l) => l.trim() === `- name: ${nombre}`);
  const inicio = lineas.findIndex((l, i) => i > paso && l.trim() === 'run: |');
  if (paso < 0 || inicio < 0) throw new Error(`${workflow}: no existe el paso «${nombre}» con run`);
  const sangria = lineas[inicio].indexOf('run:');
  const cuerpo = [];
  for (const l of lineas.slice(inicio + 1)) {
    if (l.trim() && l.search(/\S/) <= sangria) break;
    cuerpo.push(l.slice(sangria + 2));
  }
  return cuerpo.join('\n');
}

// Como el shell por defecto de Actions en Linux.
function correrPaso(workflow, nombre, opciones) {
  return bash(['--noprofile', '--norc', '-e', '-o', 'pipefail', '-c', pasoRun(workflow, nombre)], opciones);
}

module.exports = { RAIZ, carpeta, escribir, git, repo, confirmar, bash, pasoRun, correrPaso };

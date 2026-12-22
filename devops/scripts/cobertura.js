'use strict';

// Resumen de cobertura en Markdown para el resumen del run (jobs `ui` y
// `servicio` de ci-cd.yml). Lee los dos formatos que generan los proyectos:
//   lcov.info              Vitest y node --test (apps)
//   jacocoTestReport.xml   JaCoCo (core-api; Sonar no analiza Groovy)
//
// Uso: node devops/scripts/cobertura.js <nombre> <reporte>... >> "$GITHUB_STEP_SUMMARY"
// Falla si no hay reportes o si vienen vacíos: una cobertura que deja de
// medirse no debe pasar en silencio.

const fs = require('node:fs');

function deLcov(texto) {
  const suma = (clave) => [...texto.matchAll(new RegExp(`^${clave}:(\\d+)`, 'gm'))].reduce((t, m) => t + Number(m[1]), 0);
  return { lineas: { cubiertas: suma('LH'), total: suma('LF') }, ramas: { cubiertas: suma('BRH'), total: suma('BRF') } };
}

// Los totales del reporte son los <counter> que van después del último paquete.
function deJacoco(xml) {
  const totales = xml.slice(xml.lastIndexOf('</package>') + 1);
  const contador = (tipo) => {
    const m = new RegExp(`<counter type="${tipo}" missed="(\\d+)" covered="(\\d+)"/>`).exec(totales);
    return m ? { cubiertas: Number(m[2]), total: Number(m[1]) + Number(m[2]) } : { cubiertas: 0, total: 0 };
  };
  return { lineas: contador('LINE'), ramas: contador('BRANCH') };
}

function leer(texto) {
  return texto.trimStart().startsWith('<') ? deJacoco(texto) : deLcov(texto);
}

function resumen(nombre, textos) {
  const total = { lineas: { cubiertas: 0, total: 0 }, ramas: { cubiertas: 0, total: 0 } };
  for (const texto of textos) {
    const parcial = leer(texto);
    for (const medida of ['lineas', 'ramas']) {
      total[medida].cubiertas += parcial[medida].cubiertas;
      total[medida].total += parcial[medida].total;
    }
  }
  if (total.lineas.total === 0) throw new Error(`${nombre}: no hay cobertura en los reportes`);
  const celda = ({ cubiertas, total: de }) => (de ? `${((100 * cubiertas) / de).toFixed(1)} % (${cubiertas}/${de})` : '—');
  return `### Cobertura de ${nombre}\n\n| Líneas | Ramas |\n|---|---|\n| ${celda(total.lineas)} | ${celda(total.ramas)} |\n`;
}

if (require.main === module) {
  const [nombre, ...reportes] = process.argv.slice(2);
  console.log(resumen(nombre, reportes.map((r) => fs.readFileSync(r, 'utf8'))));
}

module.exports = { resumen };

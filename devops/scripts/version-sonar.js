'use strict';

// sonarqube.yml: versión que se envía como sonar.projectVersion en el
// análisis de staging, la rama principal en SonarQube Cloud (plan Free).
// Es la próxima versión, la misma que muestra el resumen de staging: así el
// «código nuevo» (definición Previous version) es todo lo que entró desde el
// último release, y vuelve a cero solo cuando sale la promoción.

const { proximaVersion } = require('./version.js');
const { listarTags } = require('./release-notes.js');

async function versionSonar({ github, context, core }) {
  const { owner, repo } = context.repo;
  const proxima = proximaVersion((await listarTags({ github, owner, repo })).map((t) => t.name));
  if (!proxima) {
    core.notice('No existe el tag base v1.0.0: el análisis va sin versión. Corre devops/setup-repo.sh.');
    core.setOutput('version', '');
    core.setOutput('desde', '');
    return;
  }
  core.setOutput('version', proxima.proxima);
  core.setOutput('desde', proxima.ultima.tag);
}

module.exports = { versionSonar };

# US-72 · Impedir que un modelo sin aprobar decida en producción

Jira: AL-98. Revisión del 2026-12-29 sobre `rol/seguridad` (`05fb208`). Casi todo ya estaba hecho; se cerraron dos huecos.

## Criterios de aceptación

| Escenario | Estado | Dónde se comprueba |
|---|---|---|
| Candidato evaluado: se aprueba solo si cumple todos los criterios | Cumple | `test_el_candidato_se_aprueba_solo_si_cumple_todos_los_criterios`, uno por uno |
| Muestra temporal y socios distintos | Cumple, con la limitación del [doc 24](../../../dev/pjl-credito/docs/compliance/24-entrenamiento-validacion-ml.md): el orden y el socio son aproximados | `test_la_validacion_excluye_lo_que_no_puede_juzgar` y `separar` en `validar.py` |
| Modelo sin marca: core-api ignora su PD en producción | Cumple | `EquivalenciaExcelTest.enProduccionUnModeloNoAprobadoNoInterviene` |
| Reversión: sin el modelo decide el GLM v15 | Cumple. Al cambiar la carpeta hay que reiniciar scoring-ml | `elModeloIgnoradoQuedaEnLaEvaluacionYNoCambiaElResultado` y `test_el_modelo_anterior_se_recupera_quitando_el_montado` |

## Huecos corregidos

1. **La marca bastaba.** Con `apto_produccion: true` decidía cualquier modelo: sin acta, sin pasar los criterios o con otro archivo. Ahora scoring-ml exige las cuatro cosas ([README](../../../dev/pjl-credito/scoring-ml/README.md)).
2. **No quedaba rastro.** El modelo ignorado solo aparecía en el log. Ahora su versión se guarda en la evaluación.

## Privacidad

- En el historial de Git no hay libros Excel, cuadernos ni modelos entrenados. `modelos/` está excluida de Git y de la imagen.
- El vector del modelo no tiene nombres, identificaciones, contactos ni direcciones.
- La evidencia publicada trae solo cifras agregadas.

## Pendiente

- [ ] **Modelo del Colab `xgb-pjl-real-20261227`:** Arquitectura adjuntó el 28/12 en AL-98 el cuaderno y la ubicación de los artefactos. Seguridad aún no tiene acceso a la carpeta. Falta leer `validacion.json`: el campo `apto`, los cinco criterios y, sobre todo, el error de calibración, que es el que no pasó el candidato anterior.
  - El AUC publicado (0,8220) no sirve para aprobarlo. El prefijo `xgb-pjl-real-` es el de `entrenar.py`, que separa la muestra al azar e incluye la cuota; los criterios se miden con `validar.py`, que separa por tiempo y por socio.
  - Sus metadatos son anteriores a este cambio y no traen `criterios_cumplidos` ni `sha256_modelo`: para aprobarlo habrá que repetir `validar.py`. El modelo que se aprueba es el que ese script genera (`xgb-pjl-cand-`).
- [ ] **Acta y umbrales:** los aprueba Riesgos. Este cambio no aprueba ningún modelo.
- [ ] **Acceso a la carpeta del modelo en producción:** los metadatos no van firmados. Quien escriba en ella puede falsificar la aprobación.

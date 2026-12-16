# 34. Segunda revisión técnica del SAD v2.2.0

16 de diciembre de 2026 · Rama `feat/scoring-sin-historial-buro` · Prototipo UAT

## 1. Resumen ejecutivo

Se resolvieron y verificaron las siete observaciones. Las dos bloqueantes eran contradicciones entre el Word y el comportamiento de SD-03. Las observaciones 03 a 05 requerían precisión documental y pruebas. La 06 era un defecto funcional preexistente de gravedad alta. La 07 era una descripción preexistente incorrecta del nivel y la tasa. La revisión transversal detectó además que la validación SQL contaba tres rellenos como una mezcla válida.

La rama estaba limpia antes de empezar. No se cambió de rama ni se hizo commit, push o merge. Los valores de prueba son sintéticos. La cooperativa conserva la decisión sobre el SAD, la ratificación financiera y las condiciones de operación.

- [SAD v2.2.0 generado](../../../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx)
- [Evidencia de ejecución, resultados y huellas](evidencias/segunda-revision-2026-12-16.log)
- [ADR 0008](../adr/0008-socio-sin-historial-buro.md) y [matriz vigente](02-matriz-trazabilidad.csv)

## 2. Estado y comparación

Las ubicaciones del generador corresponden a los bloques `B` de la plantilla original. Los identificadores T se refieren al catálogo de esta segunda revisión. Los nombres históricos que aparecen en los registros SQL tienen numeración propia.

| ID | Observación | Prioridad original | Antes | Solución y justificación | Estado y evidencia |
|---|---|---|---|---|---|
| 01 | SD-03, CU-3.3 y CU-3.4 | Bloqueante | Se garantizaban PD interna, verificación y categoría | B[239–240] y tabla de alternativas de §7 distinguen KISS y producto 25. La nota de la figura 7.3 prevalece y las flechas precisan la condición. Los filtros pueden rechazar | Resuelta. T01–04, T28 |
| 02 | Rellenos de `tb_evaluacion` | Bloqueante | Solo se explicaban las tres PD y el validador aceptaba 1/1/1 como 60/40 | B[335] identifica el modelo y los seis valores. El validador comprueba por separado rellenos, copia KISS y mezcla | Resuelta. T08–10, T30 y sección oracle del registro |
| 03 | Score de proveedor 0 | Menor | La tabla y la ADR sugerían que siempre quedaba vacío | §4.7 y Tabla 10.2 separan el dato original, el vector y los fallos. INC-01 ya usaba NVL sobre la consulta válida | Resuelta. T05–07, T17–20 |
| 04 | PD maestra | Menor | §4 universalizaba 60/40 y A–E | B[38,42,75,78,83,88,151,156] y resúmenes de §§7–10 condicionan la mezcla y la clasificación. Se conserva la fórmula para dos PD válidas | Resuelta. T01–04 y T22 |
| 05 | INC-01b | Menor | Tabla 11.3 sin fallos de integración | Se documenta el conteo mensual por acción según el SQL. Sin tasa ni meta añadida | Resuelta. T18–21, T29 |
| 06 | Capital superior al flujo | Preexistente funcional, alta | USD 300 aceptados y persistidos con flujo de USD 271 | La API controla fallo, condiciones iniciales y ajustes. Se valida antes de escribir. La pantalla presenta el límite, monto y plazo | Resuelta. T11–16. Registro, líneas 3–6 y 299–307 |
| 07 | Categoría y tasa | Preexistente documental | Se confundían nivel y riesgo, y se atribuía la tasa a la categoría | B[90,93,98,103,152,156,247,335] y expediente distinguen nivel, TNA óptima, precio y tasa aplicada | Resuelta. T22–26 |

## 3. Evidencia técnica y trazabilidad

### Capacidad y resolución manual

Se aplicó el escenario A por la [regla de cupos escalonados](../../scoring-ml/conocimiento/nanocredito-digital.md), los parámetros existentes del producto 25 en `02_catalogos.sql` y la capacidad obligatoria de ADR 0008. El máximo entre niveles ya usado por el motor sin historial es el límite superior de lo que cualquiera de ellos puede financiar. La prueba de superar el mínimo solo permite continuar a revisión. No se encontró una excepción por acta que permita exceder ese máximo.

`cupo.flujo` expresa capital en USD. `porFlujo` calcula el valor presente de la cuota obtenida al multiplicar ingreso por factor del nivel, con tasa del perfil, menor plazo entre propuesta y máximo del nivel y redondeo al dólar. Se respetan el límite evaluado y el recalculado. `flujo_disponible` es el saldo mensual y `capacidad.cuotaMaxima` es una cuota KISS. Ninguna de esas dos magnitudes se compara directamente con capital.

Con historial, el nivel limita cupo y plazo. Sin historial, usar el máximo de flujo no asigna un nivel. Ambos casos controlan cuota/ingreso y carga total. Sin evidencia de cupo o con flujo cero, el backend devuelve 422. En KISS se conserva el ajuste de capital por cuota máxima y se impide que el mínimo fuerce una cuota inviable. La excepción back-to-back requiere historial. El control previo del acta protege también a los demás productos ante cambios de plazo.

- El fallo usa `PUT /api/v1/decisiones/{id}/comite/fallo` con `montoAprobado` y `plazo`. Si faltan, se validan los de la solicitud. El rol y el acta siguen siendo obligatorios.
- `PUT /api/v1/decisiones/{id}/condiciones` usa `montoAprobado` y `plazoMeses`. Por defecto recupera el fallo prioritario. No permite elevar el capital sobre la decisión final. La aceptación o firma sigue cerrando los ajustes.
- En la prueba inicial con sueldo sintético de USD 350 a cuatro meses, las dos rutas habían devuelto 200. Tras corregir, la misma propuesta de USD 300 recibió 422 y el intento de fijar condiciones sin aprobación recibió 409. En un expediente independiente, USD 271,01, omitir el monto o acortar el plazo dieron 422 sin registrar fallo. USD 271 fue aceptado y se ajustó a USD 270. Los cambios inválidos posteriores conservaron ese importe.
- El alcance son las nuevas decisiones y modificaciones. No se recalcularon expedientes históricos. Antes de adoptar la solución conviene revisar ofertas previas aún abiertas que excedan capacidad.

### Datos y tasas

En el modelo `nano-digital-v2-sin-pd` se guardan `pd_interna = pd_buro = pd_maestra = 1.0`, `score_num = 0`, `categoria = E` y `punto_corte = 0` por restricciones NOT NULL. El discriminador es `modelo`. Las vistas y `resultado` omiten o anulan estos indicadores. CAL-02 y el informe de backtesting excluyen dicho modelo. Una E real con corte cero se conserva. En KISS sin historial `pd_buro` repite técnicamente la interna y `fuentePdBuro` identifica la ausencia.

En KISS el precio de evaluación es `max(tarifa, min(TNA óptima, techo TNA))`. El techo procede de la TEA configurada. Si la tarifa supera el techo, el motor conserva el piso y señala `tarifaSuperaTecho`. No se certificó la vigencia normativa del tarifario. La tasa de condiciones es `max(e.tasa, pricing.tasaAplicable × 100)` con redondeo superior a dos decimales. En el producto 25 ambas tasas corresponden al perfil y la TNA óptima sin PD queda indeterminada. La tasa aplicada se encuentra en `tb_condicion_credito.tasa_nominal`.

| Concepto | Código fuente | SAD | ADR | Diagrama | Estado |
|---|---|---|---|---|---|
| PD maestra | MotorScoring.evaluar, MotorNanocredito.evaluar | §§4.3, 4.4, 4.7 | 0002 y 0008 | 4.7 y SD-03 | Verificada con y sin historial |
| Ausencia de historial | SolicitudServicio.consolidar, EvaluacionServicio.armarEntrada | §§4.7, 7 | 0008 | SD-02 y SD-03 | Verificada |
| Puntaje 0 | puntajeBuro, score_buro | §4.7 y Tabla 10.2 | 0008 | 4.7 | Verificado en vector y Oracle. Semántica de AVAL pendiente |
| Valores de relleno | SIN_PD, resultado, 04_vistas, CAL-02 | §10.3 | 0008 | ER 10.3 y SD-03 | Verificados |
| Categoría A–E | CORTES y ck_eval_categoria | CU-3.4 y §10.3 | 0002 y 0008 | CU-03 y SD-03 | Verificada |
| Nivel Oro/Plata/Bronce | detalle.puntaje.nivel en CLOB JSON | §§4.4, 10.3 | 0008 | SD-03 | Verificado |
| Capacidad de pago | porFlujo, validarOferta, condiciones | §§4.7, 7 | 0008 | 4.7 y SD-04 | Verificada |
| Condiciones del comité | resolverComite, validarAprobacion, definirCondiciones, guardarCondiciones | CU-4.2 y CU-4.3 | 0008 | SD-04 | Verificadas |
| Tasa aplicable | MotorScoring.condiciones, tasaPara | §§4.3, 7, 10.3 | 0008 | SD-04 | Cálculo verificado |
| INC-01 | inclusion-y-cartera.sql, final_ y clasificada | Tabla 11.3 | 0008 | SD-02 a SD-04 como fuentes | Verificado |
| INC-01b | tb_auditoria e integración HTTP | Tabla 11.3 | 0008 | SD-02 como fuente | Verificado |
| INC-02 | matriz y clasificada en el SQL | Tabla 11.3 | 0008, precedencia | 4.7 y SD-03 | Verificado |

INC-01 usa la decisión final y la fuente explícita. A falta de esta, una consulta oportuna con 0 o NULL significa sin historial. Consulta ausente y posterior se distinguen. INC-01b agrupa por mes y acción las filas de integración para buró y central con `INTEGRACION_FALLA`, `INTEGRACION_CIRCUITO_ABIERTO` o `INTEGRACION_RESPUESTA_INVALIDA`. Son llamadas, sin denominador. INC-02 separa elegibilidad, política, capacidad y riesgo. Las consultas originales no necesitaron modificación.

## 4. Archivos modificados

Las rutas se expresan desde `dev/pjl-credito`. Los servicios se ubican en `core-api/src/main/groovy/ec/coop/pjl/credito/control/`. V9 corresponde a `../../docs/V9/`.

| Archivo | Tipo de cambio | Observación | Justificación |
|---|---|---|---|
| MotorNanocredito.groovy | Motor | 06 | Reutilizar el valor presente en scoring y oferta |
| MotorScoring.groovy | Motor | 06 | Validar capacidad según producto y póliza |
| EvaluacionServicio.groovy | Servicio | 03, 06 | Aislar el mapeo del score y compartir validación antes de persistir |
| SolicitudServicio.groovy | Servicio | 06 | Validar fallo y respetar capital de la decisión |
| web-trx/src/app/paginas/expediente.ts y expediente.html | Interfaz | 02, 06, 07 | Exponer límite, monto, plazo y origen de la tasa. Distinguir score cero de ausencia |
| database/01_esquema.sql | Solo comentarios | 02–04, 07 | Precisar la interpretación sin cambiar DDL |
| database/migraciones/2026-12-14_sad_v2_1_0_validacion.sql | Validación de lectura | 02, 04 | Separar modelos y rellenos |
| tests/core-api/ec/coop/pjl/credito/MotorScoringTest.groovy | JUnit | 03, 06, 07 | Vector, límites, niveles y precio |
| web-trx/src/app/paginas/expediente.spec.ts | Vitest | 06 | Propuesta inicial dentro del flujo |
| tests/database/inclusion_cartera_test.py | SQL | 02, 03, 05 | E real y fallos frente a consultas exitosas |
| tests/e2e/riesgos_sad.py | E2E | 06 | HTTP directo y persistencia tras intento inválido |
| tests/documentacion/verificar_sad_word.py | Control documental | 01–05, 07 | Texto, relaciones, imágenes y tabla de indicadores |
| README.md, docs/adr/0002-pd-hibrida-60-40.md y docs/adr/0008-socio-sin-historial-buro.md | Documentación | 01–07 | Acotar la mezcla, documentar límites y datos |
| scoring-ml/conocimiento/{metodologia-kiss-glm-v15,nanocredito-digital,politicas-sad}.md | Fuentes de explicación | 01, 04, 06, 07 | Alinear explicaciones con cada metodología |
| scripts/generar_sad_v2_2_0.py | Generador Word | 01–07 | Corregir casos, fórmulas, tablas y referencias |
| scripts/generar_figuras_cu.py y V9/diagramas/{vista-general,cu-03}.svg | Generador y vectores | 01, 04, 06, 07 | Condicionar score, categoría y cupo |
| V9/diagramas/{scoring-hibrido,sd-00,sd-03,sd-04}.puml | Actividad y secuencias | 01, 03, 04, 06, 07 | Distinguir ramas, validaciones y tasa de perfil |
| V9/img/{vista-general,cu-03,scoring-hibrido,sd-00,sd-03,sd-04}.png | Imágenes generadas | 01, 03, 04, 06, 07 | Figuras 4.0, 4.3, 4.7, 7.0, 7.3 y 7.4 |
| V9/SAD_Padre_Julian_Lorente_v2.2.0.docx | Word generado | 01–07 | Propuesta actualizada |
| docs/compliance/02-matriz-trazabilidad.csv, este informe y su registro | Trazabilidad | 01–07 | Precisar evidencia sin reclasificar requisitos |

## 5. Pruebas y evidencia

El [registro consolidado](evidencias/segunda-revision-2026-12-16.log) contiene extractos sin datos de autenticación, resultados JUnit por clase y las huellas finales. Los totales combinan pruebas y comprobaciones individuales según el ejecutor. Las filas marcadas como subconjunto se incluyen en otras filas.

| Tipo | Ejecutadas | Correctas | Fallidas | No ejecutadas |
|---|---:|---:|---:|---:|
| JUnit de backend, incluidas 38 de motores | 100 | 100 | 0 | 0 |
| Integración de contratos y resiliencia, subconjunto JUnit | 14 | 14 | 0 | 0 |
| Persistencia, integridad y PD en Oracle | 17 | 17 | 0 | 0 |
| SQL de inclusión y cartera | 38 | 38 | 0 | 0 |
| Comité y condiciones, subconjunto E2E de líneas 217–222 y 301–304 | 10 | 10 | 0 | 0 |
| E2E CU-01 a CU-06 | 32 | 32 | 0 | 0 |
| E2E riesgos y recuperación | 82 | 82 | 0 | 0 |
| Angular Vitest | 51 | 51 | 0 | 0 |
| scoring-ml pytest | 27 | 27 | 0 | 0 |
| Documentación, pytest de sad_word | 8 | 8 | 0 | 0 |
| Validaciones del Word generado | 42 | 42 | 0 | 0 |

| Escenarios | Evidencia y resultado |
|---|---|
| T01, T02, T03, T04 | MotorScoringTest y riesgos. Sin PD, rechazo por capacidad, verificación si procede y regresión con buró. Se conservaron los casos de póliza con y sin historial |
| T05, T06, T07 | puntajeDelProveedorYVectorSonDistintos, IntegracionContratosTest e IntegracionResilienciaTest. Se probaron score positivo, 0, null, ausencia de fila, 404 y fallo técnico por capas |
| T08, T09, T10 | Riesgos y SQL. Valores crudos, vistas, línea de tiempo, respuesta del comité y control de E con score cero de otro modelo |
| T11, T12 | Aprobación y condiciones con PD null y tasa del producto, HTTP 200 en ambas |
| T13, T14, T15, T16 | Límites inferior, igual y superior, flujo cero o ausente, plazo corto, monto omitido, payload directo y edición posterior. Ver §3 |
| T17, T18, T19, T20, T21 | 38 comprobaciones SQL con rollback, incluido el cierre de categorías de INC-02. Un fallo sin evaluación no entra en INC-01 |
| T22, T23 | E2E de persistencia y pruebas Oro, Plata y Bronce. La categoría A–E y el nivel se leen por separado |
| T24, T25, T26 | tasaFinalEsLaMayorDelProductoYElPricing, limitesDelFlujoSinPdAlDefinirYModificarCondiciones y E2E de tasa nominal |
| T27, T28, T29, T30 | Verificador del DOCX y segunda generación. Figuras, Tabla 11.3 y seis descripciones comprobadas |

### Comandos y entorno

Docker Compose aislado `pjl-rev2` con Oracle Free 23, correo, scoring-ml y core-api en perfil simulador. Se usó el JAR compilado en `core-api/build/libs/core-api.jar`, montado en la imagen local de la aplicación, y las políticas actuales montadas en scoring-ml. Se aplicaron los intervalos de programador de CI. Los contenedores se detuvieron al terminar y los volúmenes se conservaron. La conexión SQL se proporcionó por variable de entorno. No se publican secretos.

Comandos principales ejecutados, con las rutas internas de los contenedores cuando corresponde. Los prefijos de transporte Docker y la redirección de registros se omiten para facilitar su lectura.

~~~sh
# Gradle 8.14.3 y JDK 21 desde core-api
bash ./gradlew --no-daemon --console=plain --max-workers=2 test --rerun-tasks
bash ./gradlew --no-daemon --console=plain --max-workers=2 test bootJar codenarcMain codenarcTest spotbugsMain --continue

# Angular en copia temporal de web-trx, Node 22
npm ci --prefer-offline --no-audit --no-fund
npm test -- --watch=false
npm run build

# Python y verificación de contratos
python -m pytest /pruebas -q -p no:cacheprovider
python3 -m pytest tests/scripts/test_sad_word.py -q -p no:cacheprovider
python -X utf8 scripts/generar_contratos.py --verificar
python -X utf8 scripts/generar_diagramas_sad.py --verificar
python -I -X utf8 tests/database/inclusion_cartera_test.py --oracle-contenedor pjl-rev2-oracle-1
python -I -X utf8 tests/e2e/flujo_sad.py --api http://127.0.0.1:18083
python -I -X utf8 tests/e2e/riesgos_sad.py --api http://127.0.0.1:18083 \
  --oracle-contenedor pjl-rev2-oracle-1 --ml-contenedor pjl-rev2-scoring-ml-1 \
  --api-contenedor pjl-rev2-core-api-1 --programador-rapido --exigir-completo
sqlplus -s "$PJL_E2E_ORACLE_CONEXION" @migraciones/2026-12-14_sad_v2_1_0_validacion.sql
~~~

La primera llamada E2E ocurrió durante el arranque. Se comprobó `/actuator/health/readiness` y se repitieron los dos recorridos completos. Oracle, la API y scoring-ml fueron locales, con proveedor simulado y una réplica de la API. No se ensayaron varias réplicas, el proveedor real ni un despliegue institucional.

`bootJar` y Angular compilaron. Los contratos conservaron 61 operaciones y 19 esquemas. CodeNarc informó cero P1 y avisos P2/P3 (21/17 en main y 2/33 en test). Gradle finalizó correctamente, pero **SpotBugs devolvió código 3**. El análisis fue incompleto por seis clases de cierres Groovy ausentes. El SARIF contiene dos avisos SERVLET_HEADER en UsuarioActual y FiltroCorrelacion, ya documentados en el informe 07. La [CI previa](evidencias/ci-local-2026-12-16-revision.log) también muestra el problema de clases. Angular avisó que expediente.css excede el presupuesto en 113 bytes. No se editó ese CSS. Pytest de scoring-ml informó 60 advertencias de dependencias. No se modificaron versiones, umbrales ni pruebas.

## 6. SAD regenerado

Se generó la propuesta v2.2.0 desde el original v2.1.0 verificado por SHA-256. En el repositorio se utiliza el Word de V9. La copia local ignorada en `docs/compliance/reservado` no es la fuente y no se sobrescribió.

~~~sh
# Desde docs/V9/diagramas, tras generar vista-general y cu-03 con generar_figuras_cu.py
PLANTUML_LIMIT_SIZE=16384 plantuml -tpng -charset UTF-8 -o ../img sd-00.puml sd-03.puml sd-04.puml scoring-hibrido.puml
rsvg-convert -o ../img/cu-03.png cu-03.svg
rsvg-convert -o ../img/vista-general.png vista-general.svg

# Desde dev/pjl-credito, con el original y V9 montados
python3 scripts/generar_sad_v2_2_0.py --original /original.docx --figuras ../../docs/V9/img --salida /v9/SAD_Padre_Julian_Lorente_v2.2.0.docx
python -I -X utf8 tests/documentacion/verificar_sad_word.py --original "$ORIGINAL" --nuevo ../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx
libreoffice -env:UserInstallation=file:///tmp/lo --headless --convert-to pdf --outdir /out /out/sad.docx
pdftotext -layout /out/sad.pdf /out/sad.txt
pdftoppm -scale-to 600 -png /out/sad.pdf /out/pagina
~~~

Se ajustaron el control de cambios, la síntesis de arquitectura, §§4, 5 y 7, la referencia de despliegue, §10.3, Tabla 10.2 y Tabla 11.3. El verificador confirmó 13 capítulos, 51 títulos numerados, 20 títulos de tabla, 54 tablas físicas y 31 figuras. Las 27 imágenes generadas coincidieron byte a byte con su PNG y se conservaron las otras cuatro del original. Las dos generaciones tienen 49 partes internas idénticas. La comprobación excluye fechas de empaquetado ZIP.

LibreOffice renderizó 125 páginas. Se inspeccionaron las páginas de casos de uso y metodología, los diagramas, el diccionario y las tablas afectadas, incluidas 14, 24–25, 36, 38–39, 45, 75, 80–83, 115–116, 119 y 121. Tras ajustar los anchos de §10.3, las cabeceras y las filas se leen completas. No se observaron imágenes rotas ni recortes en la muestra. La paginación puede variar en Microsoft Word, que no se ejecutó.

## 7. Cumplimiento y decisiones pendientes

El recuento de `estado_final` antes y después coincide por identificador. Hay 105 filas, de las cuales dos opcionales se excluyen del denominador. El cumplimiento estricto se mantiene en **82/103, 79,6 %**. Hay ocho bloqueadas, siete pendientes, cuatro parciales y dos implementadas sin verificar. Se actualizó la evidencia de CU3-02, CU3-03, CU3-07, API-05 y API-06. CU3-08 permanece bloqueado. No se recalificaron capacidades objetivo o entregas de terceros.

Queda pendiente que AVAL confirme el significado de 0 y que Riesgos ratifique ADR 0008, la ponderación, el tratamiento de las pólizas y cualquier nueva calibración. La institución debe aprobar parámetros, tarifario, rol de CU-4.3 y la propuesta del SAD. Las pruebas del prototipo no acreditan calibración ni cumplimiento regulatorio.

## 8. Dictámenes independientes

- **PR actual — APTO PARA MERGE.** Se cerraron los dos bloqueantes y las tres observaciones menores. La evidencia funcional y documental mantiene las cinco correcciones de la revisión previa.
- **Siete observaciones — COMPLETAMENTE RESUELTAS** en el alcance técnico del prototipo. El defecto preexistente 06 comprometía la capacidad obligatoria y quedó bloqueado en backend, con prueba de no escritura. La observación 07 se corrigió sin cambiar la fórmula de tasas.

No se ejecutó el merge. Estos dictámenes no autorizan producción.

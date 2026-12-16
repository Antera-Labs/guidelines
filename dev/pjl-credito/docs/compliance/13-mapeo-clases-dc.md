# 13 · Mapeo individual del diccionario de clases (SAD §6.3, DC-00…DC-06) al código

Fuente: SAD v2.1.0 §6.3 «Diccionario de Clases», pp. 38–52 (tablas extraídas con pdfplumber; 45 entidades con nombre).
Criterio: cada clase del SAD se **realiza** en el patrón BCE del prototipo (entidad = tabla Oracle, control =
servicio o motor Groovy, frontera = endpoint REST / pantalla). No se crean clases vacías ni duplicadas para imitar
el diagrama (directiva §6): cuando una clase del SAD es un paso de un caso de uso, su realización es el método
de control que lo ejecuta y la fila que persiste. Rutas relativas a `core-api/src/main/groovy/ec/coop/pjl/credito/`.

**Clases de control añadidas el 2026-12-15** (DC-06, CU-6.3): `ReporteServicio` genera y consulta el reporte diario (T `rep_diario`, `PKG_CREDITO.generar_reporte_diario`), `BacktestingNano` compara la PD estimada con la mora real del Nanocrédito y `ReporteController` las publica en `GET /reportes/**`. Pruebas: `EquivalenciaExcelTest` y `riesgos_sad.py` §D.

Leyenda de realización: **T** tabla/vista Oracle · **C** control (servicio/motor) · **F** frontera REST/UI ·
**R** rol RBAC (`shared/core-security` `Rol`) · **A** adaptador de integración (simulador en dev/UAT; real = [Objetivo]).
Prueba: **U** JUnit (`tests/core-api`) · **E** `tests/e2e/flujo_sad.py` · **R** `tests/e2e/riesgos_sad.py` ·
**N** `tests/navegador/navegador_sad.py` · **K** `deployments/kind-local/verificar.sh`.

## DC-01 · Solicitud y captación (CU-01)

| Clase SAD (estereotipo) | Operaciones SAD | Realización | Prueba | Equivalencia / diferencia |
|---|---|---|---|---|
| ClienteSolicitante (actor) | iniciarRecepcionDeSolicitud, realizarRecoleccionDocumental | R `SOCIO` · F `POST /movil/solicitudes`, `POST /movil/solicitudes/{id}/documentos` | E, R, N | El cliente actúa por la app-socio; sin clase propia (actor). |
| AsesorNegocios (actor) | ejecutarRecepcionDeSolicitud, iniciarValidacionIdentidadKYC | R `ASESOR` · F `POST /solicitudes`, `POST /solicitudes/{id}/kyc` | E, R | Actor → rol. |
| RecepcionDeSolicitud (CU-1.1) | registrarDatosDelCliente, definirMontoYPlazo, registrarDestinoDelCredito | T `tb_solicitud_credito`, `tb_actividad_economica`, `tb_situacion_financiera` · C `SolicitudServicio.crear` · F `POST /solicitudes` | E | Las tres operaciones son un único comando transaccional (`crear`): monto, plazo y destino se validan y guardan juntos. |
| ValidacionDeIdentidadKYC (CU-1.2) | verificarCedulaDeIdentidad, validarDatosRegistroCivil, consultarListasRestrictivasPLAFT | T `tb_validacion_kyc` · C `SolicitudServicio.validarIdentidad`, `Cedula.valida` (shared-core-security) · A `ServiciosExternosCliente.registroCivil/listasRestrictivas` | U (`validaCedulaEcuatoriana`, `comparaNombresContraElRegistroCivil`), E (422 PLA/FT) | 1:1 por operación. |
| RecoleccionDocumental (CU-1.3) | recolectarIngresosYRolesDePago, recibirDeclaracionesTributarias, registrarRespaldosYGarantias | T `tb_documento` · C `SolicitudServicio.registrarDocumento` · A `NubePrivadaCliente.guardarDocumento` · F `POST /solicitudes/{id}/documentos` | E | Un solo método parametrizado por `tipo`. `RESPALDO_GARANTIA` lleva el tipo y el valor de la garantía; sin eso no puntúa (§L). |
| BDSolicitudes (actor sec.) | almacenarRecepcionDeSolicitud | T `tb_solicitud_credito` (Oracle `SCORE_PJL`) | E | Base de datos, no clase. |
| ServicioRegistroCivil (actor sec.) | procesarVerificacionCedulaYDatosCiviles | A `ServiciosExternosCliente.registroCivil` → simulador `/sim/externos` | E | Integración real bloqueada (INT-03). |
| OficialCumplimientoPLAFT (actor sec.) | ejecutarConsultaListasRestrictivasPLAFT | R `CUMPLIMIENTO` · A `listasRestrictivas` · estado `BLOQUEADA` | E, R | Integración UAFE real bloqueada (INT-05). |
| RepositorioExpedienteDigital (actor sec.) | almacenarRecoleccionDocumental | A `NubePrivadaCliente` (simulado) · PVC `expediente` en K8s | E, K | Nube privada real [Objetivo]. |

## DC-02 · Recolección y consolidación de datos (CU-02)

| Clase SAD | Operaciones SAD | Realización | Prueba | Equivalencia / diferencia |
|---|---|---|---|---|
| AnalistaCreditoDatos (actor) | solicitarRecoleccionDatosInternos, solicitarConsultaDatosExternos, recibirDatosConsolidados | R `ANALISTA` · F `POST …/datos-internos`, `POST …/datos-externos` | E | Actor → rol. |
| RecoleccionDatosInternos (CU-2.1) | consultarHistorialConLaEntidad, evaluarSaldosYAhorros, analizarComportamientoPagoInterno | T `tb_datos_internos` · C `SolicitudServicio.validarDatosInternos` · A `CoreBancarioCliente.socio` | E | Un comando que guarda historial, saldos y comportamiento. |
| ConsultaDatosExternos (CU-2.2) | consultarBuroDeCredito, consultarCentralDeRiesgosSBSEPS | T `tb_consulta_externa` (BURO_CREDITO, CENTRAL_RIESGOS_SEPS) · C `SolicitudServicio.consultarExternosEnParalelo` (CompletableFuture, 20 s) | E, R (concurrencia) | 1:1; en paralelo como pide SD-02. |
| IntegracionYLimpiezaDatos (CU-2.3) | depurarRegistrosEInconsistencias, imputarValoresFaltantes, normalizarYEstandarizarVariables | T `tb_feature_vector_local` · C `EvaluacionServicio.armarEntrada` + `guardarVector` | E | Las tres operaciones viven en `armarEntrada` (imputaciones contadas en `valores_imputados`). |
| CoreBancarioDatosInternos (actor sec.) | procesarConsultaHistorialSaldosYComportamiento | A `CoreBancarioCliente` → simulador `/sim/core` | E | Core real bloqueado (INT-01). |
| BuroCentralRiesgosSBSEPS (actor sec.) | procesarConsultaBuroYCentralDeRiesgosSBSEPS | A `ServiciosExternosCliente.buro/centralRiesgos` | E | Bloqueado (INT-02, INT-04). |
| MotorIntegracionDatos (motor) | ejecutarDepuracionImputacionYNormalizacion | C `EvaluacionServicio.armarEntrada` disparado por el evento `DatosConsolidados` | E, R | Mismo control que CU-2.3. |

## DC-03 · Evaluación y score (CU-03, automático)

| Clase SAD | Operaciones SAD | Realización | Prueba | Equivalencia / diferencia |
|---|---|---|---|---|
| AnalistaRiesgoCrediticio (actor) | recibirCalificacionYScoreDelSistema | R `RIESGO` · F expediente web-trx (`GET /solicitudes/{id}`) | N | Actor → rol. |
| FiltroPolitica (CU-3.1) | validarEdadYCapacidadMinima, verificarMoraVigente, controlarUmbralSobreendeudamiento | T `tb_evaluacion.filtro_*` · C `MotorScoring.evaluar` (knock-out, incluida la mora propia) / `MotorNanocredito.evaluar` | U (`moraVigenteEsNegadoPorPolitica`, `endeudamientoProyectadoSobre70EsNegado`, `nanoRechazaPorFiltroDuro`) | Filtros como reglas del motor, cada uno con su columna. |
| AnalisisCapacidadDePago (CU-3.2) | calcularRatioCuotaIngreso, evaluarNivelDeEndeudamiento, determinarFlujoCajaDisponible | T `tb_evaluacion.ratio_cuota_ingreso/nivel_endeudamiento/flujo_disponible` · C `MotorScoring.cuotaFrancesa/pisoInec/evaluar` | U (`formulasFinancierasDelModulo`, `sinCapacidadSeNiegaYOfreceAlternativa`) | 1:1 por columna. |
| AplicacionModeloScoring (CU-3.3) | calcularPDMaestra60_40_y_RAROC, calcularProbabilidadDefaultPD, transformarAPuntajeCrediticioScore | C `MotorScoring.glm/evaluar/scoreDesdePd`, `ScoringMlCliente.pd/explicacion` · T `tb_evaluacion.pd_*`, `score_num`, `tasa_raroc`, `factores_json` | U, E (PD 60/40), R (respaldo GLM) | El estereotipo dice «LLM y RAG»: ningún LLM decide (CLAUDE.md); el RAG es TF-IDF y solo explica. |
| SegmentacionRiesgoCrediticio (CU-3.4) | evaluarPuntosDeCorteCutOffs, asignarCategoriaDeRiesgoABCDE | C `MotorScoring.CORTES` · T `tb_evaluacion.categoria`, `punto_corte` | U, E | 1:1. |
| MotorReglasPoliticas (motor) | ejecutarFiltrosDePolitica | C `MotorScoring.evaluar` (sección de filtros) | U | Mismo motor (KISS GLM v15) — fusión documentada. |
| MotorFinancieroCapacidad (motor) | calcularCapacidadDePagoAutomatica | C `MotorScoring` (capacidad 5 C's) | U | Ídem. |
| MotorScoring_GLM_v15_y_scoring_ml (motor híbrido) | ejecutarScoringHibridoMLyGLM | C `MotorScoring` + `ScoringMlCliente` → servicio `scoring-ml` (XGBoost + RAG TF-IDF) | U (`usaLaPdDelModeloMlCuandoResponde`), R (respaldo con ML caído), K (HPA) | 1:1 (dos procesos). |
| MotorSegmentacionRiesgo (motor) | ejecutarSegmentacionYEntregarAlAnalista | C `MotorScoring.CORTES` + `EvaluacionServicio.evaluar` (etapa 4.1) | E | Fusión en el motor. |

## DC-04 · Decisión crediticia (CU-04)

| Clase SAD | Operaciones SAD | Realización | Prueba | Equivalencia / diferencia |
|---|---|---|---|---|
| AnalistaCredito (actor) | recibirDictamenMatriz, derivarARevisionManualComite, definirCondicionesCrediticias | R `ANALISTA` · F `POST /decisiones/{id}/comite`, `PUT /decisiones/{id}/condiciones` | E | Actor → rol. |
| ComiteCredito (actor) | realizarRevisionManualComite | R `COMITE` · F `PUT /decisiones/{id}/comite/fallo` (acta obligatoria) | E, R (vertical 403) | Actor → rol. |
| EvaluacionMatrizDecision (CU-4.1) | cruzarScoreVsMontoSolicitado, contrastarContraPoliticaDeRiesgo, generarDictamenAutomatico | T `tb_decision` (`instancia = MATRIZ_AUTOMATICA`, `cruce_score_monto`, `cumple_politica`, `veredicto_maestro`) · C `EvaluacionServicio.evaluar` | E (idempotencia), R (concurrencia) | Sin endpoint público (SAD Tabla 7.3). |
| RevisionManualComite (CU-4.2) | analizarCasosEnZonaGris, evaluarYEmitirFalloParaMontosAltos | T `tb_decision` (`COMITE`, `acta_comite`, votos) · C `SolicitudServicio.derivarComite/resolverComite` | U (`montoAltoVaAComite`), E | 1:1. |
| DefinicionCondicionesCrediticias (CU-4.3) | asignarTasaDeInteresSegunRiesgo, definirPlazoYCupoAprobado, establecerGarantiasRequeridas | T `tb_condicion_credito` · C `SolicitudServicio.definirCondiciones`, `MotorScoring.condiciones` | U (`condicionesUsanElPricingYAjustanElCupo`), E | La BDTarifarioCondiciones del SAD es `tb_producto_credito` (tarifario) + `tb_condicion_credito`. |

## DC-05 · Formalización y desembolso (CU-05)

| Clase SAD | Operaciones SAD | Realización | Prueba | Equivalencia / diferencia |
|---|---|---|---|---|
| SocioSolicitante (actor) | (aceptación de la oferta) | R `SOCIO` · F `POST /movil/solicitudes/{id}/aceptacion` | N | Actor → rol. |
| OficialOperaciones (actor) | (instrumentar y desembolsar) | R `OPERACIONES` · F `POST /formalizaciones`, `POST /desembolsos` | E | Actor → rol. |
| JefeAgencia (actor) | (legalizar pagarés) | R `JEFE_AGENCIA` · F `PUT /desembolsos/{id}/legalizacion` | E (RBAC 403 y doble legalización 422) | Actor → rol. |
| ValidacionExpediente (CU-5.1) | (validar expediente completo) | C `SolicitudServicio.validarExpediente` · F `POST /formalizaciones/validar` | E | Las operaciones no se extrajeron del PDF (celda partida); responsabilidad 1:1. |
| InstrumentacionYFirma (CU-5.2) | registrarOperacionSegunTipo, emitirContratoPagareYTabla, validarFirmasConCedula | T `tb_condicion_credito` (`tipo_operacion`, firmas, `pendientes_garantia`, `monto_esperado`) · C `SolicitudServicio.formalizar` · `PKG_CREDITO.GENERAR_TABLA_AMORTIZACION` | E | Novación/refinanciamiento/reestructuración en `tipo_operacion`. |
| DesembolsoYLegalizacion (CU-5.3) | acreditarFondosYDebitarValores, verificarEstadoDesembolsado, legalizarYCargarPagaresCierre | C `SolicitudServicio.desembolsar/legalizar` · `PKG_CREDITO.DESEMBOLSAR/LEGALIZAR_PAGARE` · A `CoreBancarioCliente.acreditar` | E (201, duplicado 409) | Desgravamen: tasa no publicada → 0 (CU3-08 bloqueado). |

## DC-06 · Seguimiento y cobranza (CU-06)

| Clase SAD | Operaciones SAD | Realización | Prueba | Equivalencia / diferencia |
|---|---|---|---|---|
| AnalistaCarteraRiesgos (actor) | supervisarMonitoreoCarteraActiva, recibirProvisionesContables | R `CARTERA` · F `GET /cartera`, `GET /alertas`, `GET /provisiones` · pantalla Provisiones | R, N | Actor → rol. |
| GestorCobranza (actor) | ejecutarGestionDeCobranza | R `COBRANZA` · F `PUT /cobranzas/{id}` | R (gestor ajeno 403) | Actor → rol. |
| MonitoreoCarteraActiva (CU-6.1) | ejecutarScoreDeComportamiento, emitirAlertasTempranasDeDeterioro | C `Programador.monitoreoDiario` + `CandadoProgramador` → `PKG_CREDITO.ACTUALIZAR_CARTERA` · T `tb_alerta_cartera` (incl. `MORA_CRITICA`) | R (candado, MORA_CRITICA, categorías), K (réplicas) | Sin endpoint público (SAD Tabla 7.3). |
| EjecucionGestionCobranza (CU-6.2) | ejecutarGestionDeCobranzaPreventiva, …Temprana, …Judicial | T `tb_gestion_cobranza.fase` (PREVENTIVA/TEMPRANA/JUDICIAL) · C `CarteraServicio.asignarCobranza/ejecutarCobranza` | R (las tres fases, DEMANDA → JUDICIAL, auditoría) | Tres operaciones = un método con la fase como dato (la regla es la misma; cambia el estado). |
| CalculoProvisionesContables (CU-6.3) | estimarParametrosPD_LGD_EAD, calcularPerdidaEsperada_PDxLGDxEAD | T `tb_provision` (columna virtual `perdida_esperada`) · C `Programador.provisionesDiarias` → `PKG_CREDITO.CALCULAR_PROVISIONES` | R (Σ API = Σ Oracle) | Sin endpoint público de cálculo; `GET /provisiones` solo consulta. |

## Clases transversales y actores secundarios sin operaciones extraíbles

| Clase SAD | Realización | Nota |
|---|---|---|
| CoreAPI / CoreCooperativa | servicio `core-api` / A `CoreBancarioCliente` | El core real es [Objetivo] (INT-01). |
| GuardrailLOPDP | `SolicitudServicio.crear` exige consentimiento (403), `ConsentimientoServicio.firmar/revocar`, `tb_consentimiento_lopdp` | E (403 determinista), R. |
| SistemaContratosBD, SistemaContableBD, SistemaCobranzaCliente | `tb_condicion_credito` / C `ContabilidadServicio` → bandeja `INT_MENSAJE_SALIDA` (evento `MovimientoContable`) / `tb_gestion_cobranza` | U (`ContabilidadTest`), R (§J). El sistema contable real es [Objetivo] (INT-06): falta el plan de cuentas. |
| DatosConsolidados (evento) | `DatosConsolidados` + `@TransactionalEventListener(AFTER_COMMIT)` en `EvaluacionServicio.alConsolidar` | E, R (caída y recuperación). |

## Resultado

- 45 filas de mapeo (41 clases del diccionario con nombre extraído + 4 grupos transversales): todas tienen
  realización en el código, la base o un adaptador, y una prueba que la ejerce. Ninguna clase vacía añadida.
- Diferencias legítimas documentadas: fusión de motores (`MotorReglasPoliticas`, `MotorFinancieroCapacidad`,
  `MotorSegmentacionRiesgo`) en `MotorScoring` KISS GLM v15; operaciones de un paso de CU realizadas por un comando
  transaccional; «LLM y RAG» de CU-3.3 realizado como RAG TF-IDF explicativo (ningún LLM decide, regla del SAD §4).
- Diferencias obligatorias pendientes: ninguna en las clases del dominio. Las integraciones reales (actores
  secundarios) siguen bloqueadas por credenciales/contratos institucionales (10-dependencias-y-bloqueos.md).
- Límite de esta verificación: las operaciones de ValidacionExpediente y de tres actores de DC-05 no se pudieron
  extraer del PDF (celdas partidas); se mapearon por responsabilidad del CU-5.1 descrito en §4.

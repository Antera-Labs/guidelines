# 04 · Trazabilidad de la vista lógica (DC-00 a DC-06)

El SAD (§5, pp. 33–54) modela clases de dominio por etapa. El prototipo las realiza con el patrón BCE: la **entidad** es la tabla Oracle (y su vista `V_*`), el **control** es el servicio o motor, y la **frontera** es el controlador REST. La tabla resume por etapa. El **mapeo individual** de las 45 clases del diccionario del SAD (§6.3, operación por operación, con la prueba que las ejerce) está en [13-mapeo-clases-dc.md](13-mapeo-clases-dc.md). No se crearon clases vacías para imitar el diagrama: tres motores del SAD se realizan dentro de `MotorScoring` (KISS GLM v15) y esa fusión queda documentada.

| Diagrama | Etapa | Entidad (Oracle) | Control (core-api) | Frontera (REST / UI) |
|---|---|---|---|---|
| DC-00 | General integrado | `tb_solicitud_credito`, `tb_historial_solicitud`, `tb_etapa`, `tb_subetapa` | `PKG_CREDITO.AVANZAR_ETAPA` vía `Bd.avanzarEtapa` | `GET /solicitudes`, `V_BANDEJA_SOLICITUDES`, `V_LINEA_TIEMPO` |
| DC-01 | Solicitud y captación | `tb_socio`, `tb_consentimiento_lopdp`, `tb_validacion_kyc`, `tb_documento`, `tb_actividad_economica`, `tb_situacion_financiera` | `SolicitudServicio.crear/validarIdentidad/registrarDocumento`, `ConsentimientoServicio`, `Cedula` (shared-core-security) | `POST /solicitudes`, `…/kyc`, `…/documentos`; `/movil/solicitudes/**` |
| DC-02 | Recolección y consolidación | `tb_datos_internos`, `tb_consulta_externa`, `tb_feature_vector_local` | `SolicitudServicio.validarDatosExternos` → `consolidar` (`CompletableFuture`), `CoreBancarioCliente`, `ServiciosExternosCliente` | `POST …/datos-internos`, `…/datos-externos` |
| DC-03 | Evaluación y score | `tb_evaluacion` (`pd_*`, `score_num`, `categoria`, `tasa_raroc`, `factores_json`), `V_EVALUACION_SCORING` | `EvaluacionServicio` (evento), `MotorScoring`, `MotorNanocredito`, `ScoringMlCliente` → scoring-ml | Sin endpoint público (SAD) |
| DC-04 | Decisión crediticia | `tb_decision`, `tb_condicion_credito`, `V_DECISION_CREDITO` | `EvaluacionServicio` (matriz), `SolicitudServicio.derivarComite/resolverComite/definirCondiciones` | `POST /decisiones/{id}/comite`, `PUT …/comite/fallo`, `PUT …/condiciones` |
| DC-05 | Formalización y desembolso | `tb_condicion_credito`, `tb_credito`, `tb_cuota` | `SolicitudServicio.validarExpediente/formalizar/desembolsar/legalizar`, `PKG_CREDITO.DESEMBOLSAR/LEGALIZAR_PAGARE` | `POST /formalizaciones/validar`, `POST /formalizaciones`, `POST /desembolsos`, `PUT /desembolsos/{id}/legalizacion` |
| DC-06 | Seguimiento y cobranza | `tb_pago`, `tb_alerta_cartera`, `tb_gestion_cobranza`, `tb_provision`, `LST_CARTERA_ACTIVA`, `LST_MORA_4M`, `V_ALERTAS_CARTERA` | `Programador` + `CandadoProgramador`, `PKG_CREDITO.ACTUALIZAR_CARTERA/CALCULAR_PROVISIONES/REGISTRAR_PAGO` | `GET /cartera`, `GET /alertas`, `POST/PUT /cobranzas`, `GET /provisiones` |

Entidades de seguridad transversales (Usuario, Rol, ConsentimientoLOPDP, códigos de error): `shared/core-security` y `@pjl/shared-contracts`.

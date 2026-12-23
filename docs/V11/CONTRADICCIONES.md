# Contradicciones del SAD v11 para corregir en la v12

El SAD v11 (2.2.0, propuesta) se contradice en los puntos de esta lista: entre secciones, entre el texto y sus figuras, o con el código. La wiki copia el SAD tal como está, así que también las contiene.

Cada punto se comprobó contra el texto del Word, sus figuras y el código de la rama `staging` (commit `baa8b49`). La columna «Propuesta» es una sugerencia. Donde dice **Decidir**, el código no basta para saber qué versión es la correcta.

- [Corregir primero](#corregir-primero)
- [Secciones 2, 3 y 5](#secciones-2-3-y-5)
- [Sección 4: casos de uso](#sección-4-casos-de-uso)
- [Sección 6: vista lógica](#sección-6-vista-lógica)
- [Sección 7: procesos](#sección-7-procesos)
- [Secciones 8 y 9: implementación y despliegue](#secciones-8-y-9-implementación-y-despliegue)
- [Secciones 10, 11 y 12: datos, calidad y seguridad](#secciones-10-11-y-12-datos-calidad-y-seguridad)
- [Figuras que hay que volver a generar](#figuras-que-hay-que-volver-a-generar)

## Corregir primero

Estos diez puntos cambian lo que alguien entendería del sistema. El resto son omisiones, nombres y detalles.

| Punto | Contradicción |
| :--- | :--- |
| [4.1](#sección-4-casos-de-uso) | La figura 4.4 asigna la decisión al Asesor de Negocios; el texto, al Analista de Crédito. |
| [4.2](#sección-4-casos-de-uso) | La figura 4.4 fija la tasa según el riesgo; el texto dice que la categoría de riesgo no la fija. |
| [4.3](#sección-4-casos-de-uso) | CU-4.1 lo ejecuta el analista (sección 4) o el sistema solo (sección 7). |
| [7.1](#sección-7-procesos) | Una identidad no confirmada responde 422 en el texto y 200 en la figura 7.1. |
| [7.2](#sección-7-procesos) | El texto corta el flujo si fallan los filtros de política; la figura 7.3 no lo muestra. |
| [8.1](#secciones-8-y-9-implementación-y-despliegue) | El ESB se descarta en la sección 9 y se usa en las secciones 2, 7, 8 y 12. |
| [8.2](#secciones-8-y-9-implementación-y-despliegue) | La app nativa figura como Implementada, Preparada y Objetivo. |
| [8.4](#secciones-8-y-9-implementación-y-despliegue) | Se promete cifrado extremo a extremo, pero TLS termina en el Ingress. |
| [12.1](#secciones-10-11-y-12-datos-calidad-y-seguridad) | Dos códigos de OWASP Mobile no corresponden a la lista oficial de 2024. |
| [12.2](#secciones-10-11-y-12-datos-calidad-y-seguridad) | El cifrado en reposo (TDE) y el SSO tienen estados distintos según dónde se lea. |

## Secciones 2, 3 y 5

| N.º | Una parte dice | Otra parte dice | Propuesta |
| :--- | :--- | :--- | :--- |
| 2.1 | Sección 2: «release/rollback automatizado hacia QA y producción». | Tabla 2.1: el despliegue automático a producción es Objetivo. En el repositorio, `rollback.yml` solo se lanza a mano. | Decir que la publicación es automática, el rollback es manual y el despliegue a producción es Objetivo. |
| 2.2 | Tabla 2.1: siete flujos de GitHub Actions. | Hay ocho: falta `sonar-reporte.yml`. | Agregarlo y corregir la cantidad. |
| 3.1 | Sección 3: el motor y `scoring-ml` leen `tb_feature_vector_local`. | `core-api` solo borra e inserta en esa tabla (`EvaluacionServicio.groovy`, líneas 365 y 366) y `scoring-ml` no la menciona. Las figuras 4.7 y 7.3 también la muestran como entrada. | Describirla como registro del vector usado, no como fuente de lectura. |
| 3.2 | Sección 3: `scoring-ml` se consume por el contrato `openapi-v1.yaml`. | Ese archivo no describe `/v1/pd` ni `/v1/explicacion`. | Citar el contrato propio de `scoring-ml` o agregarlo. |
| 5.1 | Sección 5: cada ADR incluye contexto, alternativas y reversión. | Los ADR 0001 a 0006 no tienen alternativas ni una sección de reversión. Al 0008 le falta la reversión. Solo el 0007 cumple. | Completar los ADR o ajustar la frase. |

## Sección 4: casos de uso

| N.º | Una parte dice | Otra parte dice | Propuesta |
| :--- | :--- | :--- | :--- |
| 4.1 | [Figura 4.4](img/fig-4.4-cu-04.png): el Asesor de Negocios participa en CU-4.1 y CU-4.3. | Texto: el actor de todo CU-04 «queda unificado en AnalistaCredito». | Corregir la figura. |
| 4.2 | [Figura 4.4](img/fig-4.4-cu-04.png): «Asignación de tasa de interés según riesgo». | Texto y figura 4.0: tasa según producto y pricing. Sección 7: «La categoría A–E no fija la tasa». | Corregir la figura. |
| 4.3 | Descripción de CU-04: el AnalistaCredito ejecuta CU-4.1 en la matriz. | Sección 7 y figura 7.4: CU-4.1 es automático, sin intervención humana ni endpoint. | Decir que el sistema lo ejecuta y el analista recibe el dictamen. |
| 4.4 | Flujo de CU-06, paso 5: el AnalistaCarteraRiesgos inicia CU-6.3. | Descripción de CU-06 y sección 7: CU-6.3 lo ejecuta el sistema (02:30 en la figura 7.6). | Decir que el analista solo consulta el resultado. |
| 4.5 | Texto: CU-3.2 (capacidad) va antes de CU-3.3 (PD). | [Figura 4.7](img/fig-4.7-scoring-hibrido.png): la capacidad se calcula después de la PD. | **Decidir** el orden y usarlo en ambos. |
| 4.6 | Figuras 4.7 y 7.3: los filtros incluyen la demanda judicial. | El texto de las secciones 4 y 7 no la menciona. El código sí la aplica (`MotorScoring.groovy`). | Agregarla al texto. |
| 4.7 | Precondiciones de CU-03: exigen tres motores operativos. | El mismo caso de uso lista también `MotorScoring` entre sus actores secundarios. | Agregarlo a la precondición. |
| 4.8 | Figura 4.0: la subfase 3.3 no tiene código de capacidad y la 3.4 usa F3.3. | Las demás subfases tienen el código con su mismo número. | Usar F3.3 para el modelo y F3.4 para la segmentación, también en la sección 7. |
| 4.9 | CU-01, paso 5: «identidad , registra». | — | Quitar el espacio antes de la coma. |

**4.10. Nombres distintos para lo mismo.** Conviene elegir uno por fila y usarlo en las secciones 4, 6 y 7.

| Sección 4 | Sección 6 |
| :--- | :--- |
| `SocioSolicitante` | `ClienteSolicitante` en la etapa 1 y `SocioSolicitante` en la 5 |
| `CoreCooperativaDatosInternos` | `CoreBancarioDatosInternos` |
| `BuroAVALCentralRiesgos` | `BuroCentralRiesgosSBSEPS` |
| `MotorIntegracionDatosConsolidados` | `MotorIntegracionDatos` |
| `ComiteCreditoJefeCredito` | `ComiteCredito` |
| `MotorMatrizDecision` | `MotorMatrizDecisionBDDictamenes` |
| `BDMonitoreoCarteraMotorAlertas` | `BDMonitoreoCarteraAlertas` |
| `SocioDeudorSistemaCobranza` | `SistemaCobranzaClienteDeudor` |
| `SistemaContableProvisionesScore` | `SistemaContableBDProvisiones` |

## Sección 6: vista lógica

| N.º | Una parte dice | Otra parte dice | Propuesta |
| :--- | :--- | :--- | :--- |
| 6.1 | Texto: la figura 6.3 muestra los motores del diccionario como control. | [Figura 6.3](img/fig-6.3-dc-03.png): solo aparecen en la leyenda, realizados por `MotorScoring`. | Ajustar la frase. |
| 6.2 | El diccionario marca los motores con clave primaria. | El texto dice que no tienen tabla ni clave primaria, y que la clave viene de la 2.1.0. | Quitar la clave del diccionario. |
| 6.3 | Tabla 6.1: `PKG_CREDITO` está en la columna de control. | Figuras 6.5 y 6.6: es «entity». | **Decidir** el estereotipo. |
| 6.4 | Tabla 6.1: incluye `GuardrailLOPDP` y `CoreAPI` como clases del diccionario. | El diccionario (6.3) no tiene filas para ellas. | Agregar las filas o quitarlas de la tabla. |
| 6.5 | Etapas 1 a 3 del diccionario: los sistemas y motores relacionados tienen su propia fila. | Etapas 4 a 6: ocho clases citadas no la tienen, como `BDTarifarioCondiciones` y `CoreCooperativa`. | Agregar las ocho filas. |
| 6.6 | Figuras 6.0 a 6.6: incluyen `DatosConsolidados`, `BandejaSalida` y `Cedula`. | La tabla 6.1 no las menciona. | Agregarlas. |
| 6.7 | Tabla 6.1: incluye `BacktestingNano`, `tb_auditoria` e `int_mensaje_salida`. | Ninguna figura de la sección 6 las muestra. | Agregarlas a las figuras. |
| 6.8 | Figura 6.0: `tb_pago` pertenece a la etapa 6. | No está en la figura 6.6 ni en la tabla 6.1. | Agregarla en ambas. |
| 6.9 | Leyenda de la figura 6.5: la firma usa `tb_documento`. | La fila de la etapa 5 de la tabla 6.1 no la incluye. | Agregarla a la fila. |
| 6.10 | Figuras 6.3 y 6.6: `par_valor` y `rep_diario` son «entity». | Figura 10.3: son «complementaria». | Usar un solo estereotipo. |
| 6.11 | Figura 6.5: un crédito tiene `1..*` cuotas. | Figura 10.3: tiene `0..*`. | **Decidir** la multiplicidad. |

## Sección 7: procesos

| N.º | Una parte dice | Otra parte dice | Propuesta |
| :--- | :--- | :--- | :--- |
| 7.1 | Texto, tabla 7.2 y tabla 7.3: identidad no válida → 422 y solicitud bloqueada. | [Figura 7.1](img/fig-7.1-sd-01.png): datos no confirmados → 200 con estado OBSERVADO; 422 solo por listas PLA/FT. El código coincide con la figura. | Corregir el texto y las dos tablas. |
| 7.2 | Texto y tabla 7.2: un fragmento **break** corta el flujo si no se superan los filtros. | [Figura 7.3](img/fig-7.3-sd-03.png): no hay **break**; el flujo sigue hasta guardar la evaluación. | **Decidir** cuál describe el comportamiento real. |
| 7.3 | Texto y tabla 7.2: corren en paralelo el buró y la central de riesgos. | [Figura 7.0](img/fig-7.0-sd-00.png): corren en paralelo el core bancario y el buró. La figura 7.2 coincide con el texto. | Corregir la figura 7.0. |
| 7.4 | Tabla 7.2: el rechazo se notifica al solicitante. | Figura 7.4 y texto de SD-03: se notifica al analista. | **Decidir** a quién se notifica. |
| 7.5 | Texto de CU-4.3: se ajustan monto, plazo y garantías. | Texto de SD-00, tablas 7.2 y 7.3: se definen tasa, plazo, cupo y garantías. | Separar lo que calcula el sistema de lo que ajusta el analista. |
| 7.6 | Texto de CU-5.2 y figura 4.0: la tabla de amortización se emite al formalizar. | Tabla 7.3 y figuras 6.5 y 7.5: se genera al desembolsar. | Corregir el texto y la figura 4.0. |
| 7.7 | Texto y tabla 7.2: la cobranza judicial empieza si la mora supera un umbral. | Figura 7.6: empieza si la mora persiste y hay demanda. El código la activa al registrar la acción `DEMANDA`. | Corregir el texto y la tabla. |
| 7.8 | Texto de SD-00 y su fila en la tabla 7.2: cierre «diario / mensual». | Figuras 7.0 y 7.6 y fila de SD-06: cierre diario. | Dejar solo «diario». |
| 7.9 | Texto de CU-1.1: la respuesta devuelve `idRecepcionSolicitud`. | Texto de SD-00, tabla 7.3 y figura 7.1: devuelve `idSolicitud`. | Usar `idSolicitud`. |
| 7.10 | Texto de CU-1.3: ingresos, roles de pago y declaraciones tributarias. | Figura 7.1: cédula, ingresos, planilla y respaldos. | Unificar la lista de documentos. |
| 7.11 | Texto: SocioSolicitante participa en SD-05. | [Figura 7.5](img/fig-7.5-sd-05.png): no aparece. | Agregarlo a la figura. |
| 7.12 | Texto: lista de clases de «control». | Faltan `ParametroServicio` y `CandadoProgramador`, que las figuras 7.3 y 7.6 muestran como control. | Agregarlas. |
| 7.13 | Texto: CU-6.2 «Ejecutar gestión de cobranza» y CU-6.3 «Calcular provisiones contables». | Figura 7.6: «Gestionar cobranza y visitas» y «Calcular previsiones y reporte diario». | Usar los nombres de la sección 4 y elegir «provisiones» o «previsiones». |
| 7.14 | Texto: cada caso de uso lleva su código de capacidad, como (F3.1). | CU-3.3, CU-3.4 y CU-4.3 no lo llevan. | Agregarlos junto con el punto 4.8. |

**7.15. La tabla 7.3 no coincide con los diagramas.** Su título dice que lista los endpoints presentes en ellos.

- Faltan `POST /formalizaciones/validar`, `PUT /desembolsos/{id}/legalizacion`, `GET /cartera`, `GET /alertas` y `GET /provisiones`.
- Sobran los dos `GET` de reportes, que la figura 7.6 no muestra. El de backtesting aparece sin el prefijo `/api/v1`.
- La columna «Diagrama» omite SD-00 en siete endpoints que la figura 7.0 sí incluye: `kyc`, `documentos`, `datos-internos`, `datos-externos`, `comite/fallo`, `formalizaciones` y `cobranzas`.

**7.16. La tabla 7.2 omite fragmentos que las figuras muestran.**

| Diagrama | Fragmento que falta |
| :--- | :--- |
| SD-00 | **par** [core bancario] / [buró AVAL y SB/SEPS] |
| SD-01 | **opt** [firma en este acto] |
| SD-02 | **break** [sin consentimiento] |
| SD-03 | **alt** [producto 25] / [productos KISS GLM v15] |
| SD-04 | **opt** [fallo aprobatorio] |
| SD-05 | **alt** [expediente conforme] / [inconsistencias] |
| SD-05 | **opt** [Monto Esperado > 0] |

## Secciones 8 y 9: implementación y despliegue

| N.º | Una parte dice | Otra parte dice | Propuesta |
| :--- | :--- | :--- | :--- |
| 8.1 | Sección 9 (texto y tabla 9.2): se prescinde del ESB; `core-api` se integra directamente. | Secciones 2, 7 y 8 y figuras 8.1 y 12.1: el ESB media las integraciones o recibe los eventos. | **Decidir** si el ESB forma parte de la arquitectura objetivo. |
| 8.2 | Sección 8, tabla de capas: la app nativa está Implementada. | Tabla 2.1 y figura 9.2: Preparada, sin compilar ni publicar. Tabla 9.1 y figura 9.1: Objetivo. | Usar «Preparada» y dejar como Objetivo solo el paquete publicado. |
| 8.3 | [Figura 9.2](img/fig-9.2-topologias-canal.png): «Ingress / WAF» en verde, es decir, Implementado. | Figuras 9.1 y 12.1 y tablas 8.4 y 9.1: el WAF está Preparado. | Separar el WAF en la figura. |
| 8.4 | Tabla 9.2: «Cifrado extremo a extremo» entre el cliente y el Ingress. | Misma tabla y tabla 9.1: TLS termina en el Ingress y el tráfico interno va por HTTP. | Decir «cifrado en tránsito hasta el Ingress». |
| 8.5 | Texto de 8.3: la figura 8.1 ubica LDAP/AD, los Web Services, la observabilidad y el BI. | [Figura 8.1](img/fig-8.1-componentes-eai.png): no aparecen, y tampoco API Manager, Identity Server, BPM ni Message Queue. | Agregarlos como Objetivo o ajustar el texto. |
| 8.6 | Texto de 8.3: Redis aparece con línea discontinua. | Figura 8.1: el borde es continuo. | Corregir la figura. |
| 8.7 | Secciones 2 y 8: el API Manager es la entrada de las llamadas. | La sección 9 no lo menciona, ni en texto, ni en tablas, ni en figuras. | Agregarlo a la sección 9 como Preparado. |
| 9.1 | Tabla 9.1: las herramientas de BI están en «Ambientes Externos». | [Figura 9.1](img/fig-9.1-despliegue-fisico.png): están dentro de la subred privada de datos. | Mover el BI fuera de la subred en la figura. |
| 9.2 | Figura 9.1: el Ingress se conecta al Identity Server por OIDC/SAML2. | La tabla 9.2 no tiene esa fila. | Agregarla como Objetivo. |

**9.3. Nombres que no existen en el repositorio.** Todos son de `dev/pjl-credito`.

| El SAD cita | En el repositorio |
| :--- | :--- |
| `pjl-ingress.yaml` | `k8s/ingress.yaml` (el recurso sí se llama `pjl-ingress`) |
| `hpa-core-api.yaml` y `hpa-scoring.yaml` | El HPA está dentro de `k8s/core-api.yaml` y `k8s/scoring-ml.yaml` |
| `credit-scoring-core.jar` (también en la figura 9.1) | `core-api.jar` |
| Service `ExternalName` para Oracle en producción | No hay ninguno; `k8s/oracle.yaml` define el Service `oracle` |
| `core-api/.../seguridad/`, escrita también `core-api/../seguridad/` | El paquete `seguridad` está en `shared/core-security` |
| El Ingress «inyecta cabeceras CSP» | Las envía cada servicio, según `k8s/ingress.yaml` |

## Secciones 10, 11 y 12: datos, calidad y seguridad

| N.º | Una parte dice | Otra parte dice | Propuesta |
| :--- | :--- | :--- | :--- |
| 10.1 | Sección 10.1 y tabla 2.1: las 29 tablas `tb_*` tienen clave autoincremental. | Seis no la tienen: `tb_etapa`, `tb_subetapa`, `tb_producto_credito`, `tb_situacion_financiera`, `tb_datos_internos` y `tb_condicion_credito`. | Decir «29 tablas, 23 con clave autoincremental». |
| 10.2 | Diccionario: `veredicto_maestro` vale Aprobado, Zona Gris (Comité) o Rechazado. | La base solo acepta `APROBADO`, `RECHAZADO` y `SUJETO_VERIFICACION`. | Usar los valores de la base. |
| 10.3 | Diccionario de `tb_decision`: siete campos. | Faltan `id_solicitud` e `instancia`, obligatorios en la base y presentes en las figuras 6.4 y 10.3. | Agregarlos. |
| 10.4 | Diccionario de `tb_evaluacion`: incluye `punto_corte` y `detalle`. | La figura 10.3 no los muestra. | Agregarlos, o aclarar que la figura es un extracto. |
| 10.5 | Diccionario de `tb_socio`: incluye `actividad_economica`. | La figura 10.1 la omite y muestra `estado`, que falta en el diccionario. | Igualar ambos. |
| 10.6 | Sección 10.2: los registros de `tb_dictamen_scoring` se respaldan sin transformar. | Sección 9, fila «Base histórica»: habla de migración y conciliación. | Aclarar si los datos se migran o solo se respaldan. |
| 11.1 | Sección 3: fija metas de seguridad/LOPDP, mantenibilidad y portabilidad. | La tabla 11.1 no dice cómo medirlas, aunque el texto afirma que define la medición de cada una. | Agregar las tres filas. |
| 12.1 | Sección 12.3: «M02: Insecure Communication» y «M04: Insecure Authentication». | En la [lista oficial de 2024](https://owasp.org/www-project-mobile-top-10/2023-risks/) son M5 y M3. M2 es *Inadequate Supply Chain Security* y M4, *Insufficient Input/Output Validation*. | Corregir los códigos y evaluar si se agregan M2 y M4. |
| 12.2 | [Figura 12.1](img/fig-12.1-seguridad-integraciones.png): TDE, SSO, LDAP y MFA están Preparados. | Tablas de la sección 12: el procedimiento de TDE y la validación OIDC están Preparados, pero el TDE activo, la federación LDAP y el MFA institucional son Objetivo. Otras partes del SAD dan el TDE solo como Objetivo. | Distinguir en la figura lo probado de lo pendiente. |
| 12.3 | Leyenda de la figura 12.1: solo tres estados. | Las tablas usan también «Objetivo». | Agregarlo a la leyenda. |
| 12.4 | Fila A05/A09: la auditoría de accesos se guarda en `tb_consentimiento_lopdp`. | Tablas 6.1 y 10.1 y figura 12.1: se guarda en `tb_auditoria`. | Citar `tb_auditoria`. |
| 12.5 | Figura 12.1: cita las integraciones INT-01 a INT-07. | El SAD no las define; solo están en `dev/pjl-credito/docs/compliance`. | Definirlas o quitar la referencia. |

## Figuras que hay que volver a generar

Estas figuras necesitan cambios aunque se corrija todo el texto. Las que dependen de una decisión se indican aparte.

| Figura | Puntos |
| :--- | :--- |
| 4.0 | 4.8, 7.6 |
| 4.4 | 4.1, 4.2 |
| 4.7 y 7.3 | 3.1 |
| 6.0 a 6.6 | 6.7, 6.8 |
| 7.0 | 7.3 |
| 7.5 | 7.11 |
| 7.6 | 7.13 |
| 8.1 | 8.5, 8.6 |
| 9.1 | 9.1, 9.3 |
| 9.2 | 8.3 |
| 10.1 y 10.3 | 6.10, 10.4, 10.5 |
| 12.1 | 12.2, 12.3, 12.5 |

Dependen de una decisión: 4.7 (4.5), 6.5 y 6.6 (6.3, 6.11), 7.3 (7.2), 7.4 (7.4), 8.1 y 12.1 (8.1).

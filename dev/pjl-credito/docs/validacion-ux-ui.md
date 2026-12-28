# Validación UX/UI de PJL Crédito

Revisión estática del 28/12/2026 sobre [staging en c7c17d9](https://github.com/Antera-Labs/guidelines/commit/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713). Se contrastaron los criterios vigentes de Jira con componentes y pruebas existentes. Los ocho recorridos siguen pendientes de ejecución en un entorno de pruebas. El PR #31 queda fuera de esta línea base.

## Solicitud y captación

### [AL-35](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-35) · Documentos y consentimiento

En [Solicitud.tsx](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/app-socio/src/paginas/Solicitud.tsx), `Documentos` admite JPEG, PNG, WebP y PDF. Envía tipo y archivo, desactiva los botones durante la carga, muestra «Subiendo…» y comunica éxito o error. Para ingresos admite RUC/RISE, rol de pagos o declaración del SRI. [app.test.ts](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/app-socio/src/pruebas/app.test.ts) contempla cancelar la revocación, recibir un error y reintentarla.

**Hallazgo de accesibilidad.** Cada fila muestra el tipo en un elemento separado del botón «Subir». Al recorrer solo los botones, el nombre se repite. Comprobar con lector de pantalla y teclado que se distingue cada respaldo. Si se confirma, vincular el texto de la fila al botón y conservar «Subir» en el nombre accesible.

| Caso con datos ficticios | Resultado que debe comprobarse |
| --- | --- |
| Confirmar antes del registro por WebAuthn o credenciales sin OTP. Reabrir y luego cambiar la versión o revocar. | Una confirmación por versión vigente. Al perder vigencia se vuelve a solicitar. Distinguir revocar consentimiento de eliminar credencial. Verificar con Seguridad la versión, vigencia, huella y método registrados. |
| Con KYC y consentimiento válidos, subir un PDF y una foto. Simular un fallo y reintentar. | El éxito corresponde a 201 y huella SHA-256 en servidor. El fallo conserva los demás documentos y habilita el reintento. |
| Comparar garantía respaldada con otra sin documento, valor o código válido. Repetir tras validar datos internos. | La válida aporta cobertura. La incompleta devuelve 422 y no puntúa. Fuera de etapa se espera 409. El mensaje debe orientar sobre la corrección o el bloqueo. |

La carga de un archivo por sí sola no demuestra que la garantía aporte cobertura. Contrastar el resultado con Backend antes de cerrar el caso.

### [AL-36](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-36) · Bandeja del personal

[Panel](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/panel.ts) recorre las etapas recibidas. Las etapas 1 a 5 enlazan a solicitudes filtradas según permisos. La sexta conduce a Cartera. [Bandeja](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/bandeja.ts) limita los filtros a las primeras cinco. [Expediente](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/expediente.html) presenta la etapa, «Siguiente paso» y «Línea de tiempo».

1. Con un perfil autorizado, preparar registros en las seis etapas. Comparar cada contador con su destino. En la sexta, contrastar créditos activos con Cartera y confirmar con Arquitectura la unidad que debe mostrar el indicador.
2. Filtrar hasta obtener una lista vacía, quitar el filtro y abrir un caso con teclado. Verificar identidad del caso, etapa, cronología y acción siguiente. Repetir en pantalla estrecha y comprobar que el foco permanece visible.
3. Con perfil SOCIO, comprobar que no se exponen datos del personal y solicitar a Seguridad evidencia del 403 de la API. La guarda de [rutas](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/app.routes.ts) solo acredita el control de navegación.

[Pruebas de listas](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/listas.spec.ts) contiene escenarios de enlace a Cartera, filtros, paginación, lista vacía y apertura por teclado. El ejemplo del panel usa etapas 1 y 6. Queda pendiente verificar las seis juntas.

## Otros recorridos asignados

| Jira | Evidencia en la interfaz | Prueba de aceptación pendiente |
| --- | --- | --- |
| [AL-37](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-37) | [Solicitud](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/app-socio/src/paginas/Solicitud.tsx) muestra un aviso general de revisión. | Enviar con identidad y documentos completos. Comprobar etapa y siguiente paso tras la evaluación. En Cumplimiento, verificar que el motivo interno no aparece en el detalle ni en la respuesta al socio. |
| [AL-47](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-47) | [Expediente](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/expediente.html) distingue la ausencia de PD y presenta el score sobre 1000. | Comparar casos con y sin PD maestra. Revisar corte, categoría A–E, tres PD, factores, filtros y versión. Sin PD, evitar mostrar cero o una categoría por defecto. |
| [AL-52](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-52) | [Expediente](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/expediente.html) exige el acta del comité. | Abrir un caso SUJETO_VERIFICACION. Con acta y condiciones válidas esperar 200 y el nuevo fallo. Sin acta o excediendo capacidad o monto solicitado, esperar 422 sin guardar. Para producto 25 distinguir cupo.flujo sin historial y cupo.final con nivel. |
| [AL-54](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-54) | [Expediente](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/expediente.html) explica la revisión de ficha y declaraciones para Operaciones. | Con aprobación y ficha coherente, esperar 200 y habilitación de instrumentación. Ante inconsistencia PEPS, 409 y devolución al asesor. Verificar que la ficha original permanece intacta. |
| [AL-55](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-55) | [Solicitud](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/app-socio/src/paginas/Solicitud.tsx) bloquea ambas acciones durante el envío y presenta «Solicitud cerrada» al desistir. | Usar dos ofertas vigentes. Aceptar una y verificar la indicación de firma en agencia. Rechazar la otra, reabrir y comprobar DESISTIDA. Confirmar con Backend que el desembolso devuelve 409. |
| [AL-62](https://romeroyaguanaanthonyjoel.atlassian.net/jira/browse/AL-62) | [Crédito](https://github.com/Antera-Labs/guidelines/blob/c7c17d9ecfa94d09d0476ba6a45cdd2f6f0fd713/dev/pjl-credito/web-trx/src/app/paginas/credito.ts) ofrece Visita y Notificación. | Comparar 90 y 91 días de mora en la lista de visitas. Solo el segundo cumple el umbral. Verificar domicilio ficticio con perfil autorizado, registrar ambas acciones y contrastar el reporte diario. |

## Registro de ejecución

Por cada caso guardar clave de Jira, revisión probada, perfil, dispositivo, pasos, resultado observado y enlace a evidencia anonimizada. Registrar los bloqueos por separado. Usar datos sintéticos y omitir credenciales, identificadores personales, domicilios reales y documentos de socios. Adjuntar resultados de API cuando el criterio dependa del servidor.

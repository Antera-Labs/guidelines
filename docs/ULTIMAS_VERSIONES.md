# Últimas versiones de los entregables

Índice de la versión más reciente disponible de cada artefacto en `docs/`.
Las versiones anteriores se conservan en sus carpetas `V1`–`V9` como histórico.

_Última actualización: 23/12/2026_

## Resumen

| Artefacto | Última versión | Archivo(s) |
| :--- | :---: | :--- |
| Documento de Arquitectura de Software (SAD) | **V11** (2.2.0, propuesta) | [SAD_Padre_Julian_Lorente_v11.docx](<V11/SAD_Padre_Julian_Lorente_v11.docx>)<br>[Figuras extraídas (31)](<V11/img/>) |
| Mapa de capacidades (ArchiMate) | **V4** | [modelo_score_crediticio_v4.archimate](<V4/MapaDeCapacidades_v4/modelo_score_crediticio_v4.archimate>) |
| Diagrama de robustez | **V3** | [diagrama_robustez_6_etapas_coherente.drawio](<V3/DiagramaDeRobustez_v3/diagrama_robustez_6_etapas_coherente.drawio>)<br>[Especificacion_Diagrama_Robustez_Coherente_6_Etapas.docx](<V3/DiagramaDeRobustez_v3/Especificacion_Diagrama_Robustez_Coherente_6_Etapas.docx>) |
| Casos de uso | **V2** | [casos_de_uso_6_etapas_corregido_V2.drawio](<V2/CasosDeUsov2/casos_de_uso_6_etapas_corregido_V2.drawio>)<br>[Especificacion_Casos_de_Uso_Score_Crediticio_v2.docx](<V2/CasosDeUsov2/Especificacion_Casos_de_Uso_Score_Crediticio_v2.docx>) |
| Diagrama de secuencia | **V2** | [Diagrama_de_Secuencia_v2.drawio](<V2/DiagramaDeSecuencia_v2/Diagrama_de_Secuencia_v2.drawio>) |
| Diagrama de clases | **V1** | [diagrama_clases_6_etapas_corregido.drawio](<V1/DiagramaDeClases_v1/diagrama_clases_6_etapas_corregido.drawio>)<br>[diccionario_datos_completo_7_etapas_V1.md](<V1/DiagramaDeClases_v1/diccionario_datos_completo_7_etapas_V1.md>) |
| Modelo entidad-relación | **V1** | [modelo_entidad_relacion_v1.drawio](<V1/ModelodeEntidadRelacion_v1/modelo_entidad_relacion_v1.drawio>)<br>[Modelo de datos_V1.docx](<V1/ModelodeEntidadRelacion_v1/Modelo de datos_V1.docx>) |
| Linaje de datos | **V1** | [Reporte de Linaje de Datos — Evaluación e Historial Crediticio (v1) (1).docx](<V1/LinajeDeDatos_v1/Reporte de Linaje de Datos — Evaluación e Historial Crediticio (v1) (1).docx>)<br>[linaje_datos.md](<V1/linaje_datos.md>) |
| Componentes y capacidades | **V1** | [componentes_capacidades.md](<V1/componentes_capacidades.md>) |
| SAD en Markdown (DAS) | **1.6.0** | [DAS.md](<DAS.md>) |

## Notas

- El **SAD en Word** (`V11`) es el archivo más reciente del documento de arquitectura. Declara la versión **2.2.0 (Propuesta)**, pendiente de aprobación: según el propio documento, la versión oficial vigente es la 2.1.0. Sus 31 figuras están en [`V11/img/`](<V11/img/>), nombradas con su número de figura (`fig-2.1-…` a `fig-12.1-…`).
- La [wiki del repositorio](https://github.com/Antera-Labs/guidelines/wiki) se genera desde el V11. El procedimiento está en [V11/README.md](<V11/README.md>).
- La `V9` contiene la primera propuesta de la 2.2.0, con las fuentes de sus diagramas. La V11 la reemplaza como texto del SAD.
- [DAS.md](<DAS.md>) es la versión en Markdown y declara la **1.6.0**: el contenido del Word V7 (1.5.0) más las adecuaciones al prototipo `dev/pjl-credito`, marcadas como *Implementado* u *Objetivo*. Cada adecuación está en su [Anexo A](<DAS.md#anexo-a-adecuaciones-respecto-al-sad-word>), para llevarla al Word v8.
- La `V6` y la `V7` declaran la misma versión (1.5.0) en el Resumen de Cambios. La V7 reemplaza la validación biométrica del KYC (CU-1.2, `ServicioBiometricoRegCivil`) por la validación de datos contra el Registro Civil (`ServicioRegistroCivil`); el resto del texto es igual.
- Los artefactos que se quedan en **V1** (clases, entidad-relación, linaje de datos, componentes y capacidades) no se modificaron en las versiones siguientes.
- La V3 del diagrama de robustez reemplaza a las de V1 y V2. La V4 del mapa de capacidades reemplaza a la de V3.

## Historial por versión

| Versión | Contenido |
| :--- | :--- |
| V1 | SAD v1, casos de uso, diagrama de clases y diccionario de datos, robustez, secuencia, linaje de datos, modelo entidad-relación, componentes y capacidades |
| V2 | SAD v2, casos de uso v2, robustez v2, secuencia v2 |
| V3 | SAD v3, robustez v3 (coherente), mapa de capacidades v3 |
| V4 | SAD v4, mapa de capacidades v4 |
| V5 | SAD v5 |
| V6 | SAD v6 (1.5.0: vista de despliegue en Nube Privada IaaS) |
| V7 | SAD v7 (1.5.0: KYC con validación de datos en el Registro Civil, sin biometría) y sus 24 figuras en `img/` |
| V9 | SAD 2.2.0 (primera propuesta) y las fuentes de sus diagramas |
| V11 | SAD v11 (2.2.0, propuesta: rol de CU-04 unificado en el Analista de Crédito y Vista de Despliegue revisada), sus 31 figuras y los scripts que generan la wiki |

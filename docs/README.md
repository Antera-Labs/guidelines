# Documentación del Proyecto — PJL Crédito (Antera Labs)

Índice maestro de la documentación arquitectónica y de roles vigente en el repositorio.

> **Política de versionado en Git:** este directorio conserva **únicamente la versión vigente** de cada artefacto. El historial completo de versiones anteriores (`V1`–`V11`, `DAS.md`) permanece preservado en el historial de commits, tags y Releases de GitHub, así como en la carpeta compartida del equipo en Google Drive (`ARQ - VARIOS`).

## Estructura vigente de `docs/`

| Carpeta / Archivo | Contenido vigente | Descripción |
| :--- | :--- | :--- |
| **[`sad/`](sad/)** | [`SAD_Padre_Julian_Lorente_v13.docx`](sad/SAD_Padre_Julian_Lorente_v13.docx)<br>[`img/`](sad/img/) (31 figuras) | **Documento de Arquitectura de Software (SAD v13 · v2.4.0)** bajo ISO/IEC/IEEE 42010:2022 y modelo 4+1 vistas (aprobado a nivel de arquitectura y prototipo UAT; pendiente ratificación institucional). La [Wiki del repositorio](https://github.com/Antera-Labs/guidelines/wiki) refleja su contenido completo en Markdown. |
| **[`diagramas/despliegue/`](diagramas/despliegue/)** | [`despliegue_pjl_v5.drawio`](diagramas/despliegue/despliegue_pjl_v5.drawio)<br>[`despliegue_pjl_v5.png`](diagramas/despliegue/despliegue_pjl_v5.png) | Diagrama UML 2.5 de despliegue físico vigente (v5 — Nube Privada IaaS, clúster Kubernetes `pjl-credito`, Oracle `SCORE_PJL` y adaptadores directos). |
| **[`diagramas/plantuml/`](diagramas/plantuml/)** | 29 fuentes `.puml` y `.svg` | Código fuente de diagramas 4+1 (`cu-*`, `dc-00..06`, `sd-00..06`, `er-1..3`, `arquitectura-general`, `componentes`, `scoring-hibrido`, `ciclo-vida-modelo`, `despliegue`, `topologias-canal`, `seguridad-integraciones`). |
| **[`diagramas/archimate/`](diagramas/archimate/)** | [`modelo_score_crediticio_v4.archimate`](diagramas/archimate/modelo_score_crediticio_v4.archimate) | Mapa de capacidades del negocio vigente en ArchiMate (v4). |
| **[`diagramas/modelos-drawio/`](diagramas/modelos-drawio/)** | Últimos editables vigentes | Casos de uso (v2), robustez (v3), secuencia (v2), clases y diccionario (v1), modelo entidad-relación (v1), linaje de datos (v1) y componentes/capacidades. |
| **[`roles/`](roles/README.md)** | [`arquitecto/`](roles/arquitecto/README.md) · [`base-datos/`](roles/base-datos/) · [`seguridad/`](roles/seguridad/) | Documentación, criterios de revisión y evidencias trazables por rol del equipo multifuncional. |

## Documentación técnica ejecutable del prototipo

La documentación técnica pegada al código del prototipo UAT vive en `dev/pjl-credito/`:
- [Guía del prototipo y entorno local](../dev/pjl-credito/README.md)
- [Arquitectura ejecutable y trazabilidad CU ↔ API ↔ Oracle](../dev/pjl-credito/docs/ARQUITECTURA.md)
- [Registro de decisiones arquitectónicas (ADR 0001–0009)](../dev/pjl-credito/docs/adr/README.md)
- [Contrato único OpenAPI v1 (68 operaciones)](../dev/pjl-credito/docs/openapi-v1.yaml)
- [Matriz e informes de conformidad](../dev/pjl-credito/docs/compliance/PROGRESS.md)

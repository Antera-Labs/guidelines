# 30 · Análisis del dictamen automático (ASR-04)

Fecha: 2026-12-15. Meta del SAD: 80 % de las solicitudes viables con dictamen automático.

**Resultado: 33,3 % en la muestra sintética. La meta no se alcanza.** La causa principal es un parámetro que falta: la antigüedad mínima del socio para el Nanocrédito. No se cambió ningún umbral ni la definición de solicitud viable. Datos sintéticos: esto no mide el ASR.

## Muestra

240 solicitudes de una rejilla fija de montos, plazos e ingresos, en partes iguales entre consumo, microcrédito y Nanocrédito. «Viable» es la que supera los filtros de política.

| | Solicitudes |
|---|---|
| Evaluadas | 240 |
| Rechazadas por política | 123 |
| **Viables** | **117** |
| Automáticas | 39 (21 aprobadas, 18 rechazadas por riesgo) |
| Al comité | 78 |

| Producto | Automáticas / viables |
|---|---|
| Consumo | 19 de 22 (86 %) |
| Microcrédito | 18 de 35 (51 %) |
| Nanocrédito | 2 de 60 (3 %) |

## Por qué van al comité

| Causa | Casos | ¿Es un defecto? |
|---|---|---|
| Nanocrédito sin antigüedad mínima definida | 58 | No: falta un parámetro y el sistema no lo inventa |
| 5 C's por debajo de 65 | 15 (12 de microcrédito, 3 de consumo) | No: es la política del módulo v15 |
| PD sobre el apetito, compensada por el precio | 5 de microcrédito | No: el módulo pide al comité |

## Defectos corregidos

- La mora propia no se filtraba. Con el filtro, 33 solicitudes dejan de ser viables.
- La garantía sin respaldo sumaba puntos. Ahora exige documento validado, tipo y valor.

La proporción pasa de 31,3 % a 33,3 %, pero no se corrigieron para subirla: el primer cambio rechaza más solicitudes.

## Sensibilidad

Se recalcularon los mismos 240 casos con los motores reales. El escenario base reproduce los dictámenes guardados en Oracle sin ninguna discrepancia. **Los valores de E3 a E6 son experimentales; no son una propuesta de política.**

| Escenario | Automáticas / viables | Aprobadas |
|---|---|---|
| **E0 · Código actual** | **33,3 %** | 21 |
| E1 · Sin el filtro de mora propia (antes) | 31,3 % | 25 |
| E2 · PD interna del GLM v15 | 35,0 % | 27 |
| E3 · Antigüedad mínima de 0, 6 o 12 meses | 82,9 % | 79 |
| E4 · Garante que respalda el 100 % o el 125 % | 35,0 % | 25 |
| E5 · E2 y antigüedad de 6 meses | 84,6 % | 85 |
| E6 · E5 y garante del 125 % | 90,6 % | 96 |
| **E7 · Producción sin parámetros oficiales** | **12,0 %** | **0** |

Cómo leerlo:

- **E3** da igual con 0, 6 o 12 meses porque todos los socios sintéticos superan el año. Con socios reales, el valor sí importará.
- **E3 supera el 80 %, pero depende de la mezcla.** La mitad de las viables son Nanocrédito. Sin ese producto, la proporción ponderada con la mezcla real de la cartera queda por debajo de la meta.
- **E7** es lo que pasaría hoy en producción: ninguna aprobación automática. Es el bloqueo previsto mientras no haya valores oficiales.
- Los montos de más de 20.000 dólares van siempre al comité.

## Decisiones que necesita la cooperativa

1. **Antigüedad mínima del Nanocrédito** (Riesgos). Es la que más pesa.
2. **Tasa de desgravamen, capital económico y costo del capital** (Riesgos, Gerencia, aseguradora). Sin ellas, producción no aprueba.
3. **Definición de «solicitud viable»** para el indicador y si se mide por producto.
4. **Si el corte de 65 en las 5 C's es el adecuado para microcrédito.** Cambiarlo es política de riesgo; aquí no se tocó.

Después, el ASR se mide con solicitudes reales.

## Repetir el análisis

```bash
python3 -I tests/rendimiento/medir_asr.py --api http://127.0.0.1:8080 --dictamenes 240
python3 -I tests/rendimiento/sensibilidad_dictamen.py --help
```

La mezcla de productos de la cartera es información reservada: se pasa con `--mezcla` desde un archivo fuera de Git.

Evidencia: [medición](evidencias/asr-dictamen-2026-12-15-v22.log) · [sensibilidad](evidencias/sensibilidad-dictamen-2026-12-15.json).

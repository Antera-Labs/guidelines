# Calibración y seguimiento del scoring

`logit-credito-v1.2` es la versión inicial y sus coeficientes son ilustrativos. Cada fila de `tb_modelo_scoring` conserva el JSON exacto y su SHA-256. Para publicar un candidato, inserta una nueva versión con estado `SOMBRA`, fecha de vigencia y hash calculado con `LOWER(RAWTOHEX(STANDARD_HASH(parametros, 'SHA256')))`. La API selecciona la fecha vigente más reciente por estado y registra la comparación en la evaluación. El dictamen y la oferta se calculan con la versión activa.

## Validación antes de activar un candidato

1. Define la mora objetivo y la ventana de observación antes de construir la muestra. Excluye préstamos sin tiempo suficiente para observar el resultado. Separa entrenamiento y validación por fecha de originación para evitar fuga de información, y reserva períodos posteriores para backtesting.
2. Compara KS y Gini (`2 × AUC − 1`) con los de la versión vigente. Revisa la calibración de la probabilidad de incumplimiento con tasas observadas por decil, la puntuación de Brier y el tamaño de cada grupo. Documenta intervalos de incertidumbre, población, imputaciones y exclusiones.
3. Evalúa estabilidad por cosecha y segmento. Compara aprobaciones, morosidad, errores, derivaciones al comité y cambios de decisión. El modo sombra cubre solicitudes evaluadas por el motor. Registra el sesgo de selección al estimar mora cuando solo hay resultados de créditos desembolsados.
4. Antes de promover el modelo, revisa con cumplimiento y riesgos si variables y sustitutos generan diferencias injustificadas. Evalúa diferencias de aprobación y de errores por grupos cuando exista base jurídica y tamaño suficiente. Limita el acceso, usa datos agregados o seudonimizados y documenta la revisión de LOPDP y los criterios institucionales aplicables de la SEPS.
5. Conserva el informe y la aprobación del cambio junto con la versión y el hash. Promueve el candidato a `ACTIVO` y retira la versión anterior en una sola transacción. Conserva las versiones históricas para reproducir evaluaciones y poder revertir la activación.

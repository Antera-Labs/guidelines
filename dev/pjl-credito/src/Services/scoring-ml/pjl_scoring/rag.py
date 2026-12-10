"""RAG de explicabilidad: recupera los pasajes de política que respaldan un dictamen y redacta la explicación.

La recuperación usa TF-IDF sobre la base de conocimiento (conocimiento/*.md, un pasaje por cada «## »).
La redacción es determinista, por plantilla: no envía datos del socio a ningún proveedor externo.
"""
from __future__ import annotations

import re
from pathlib import Path

from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.metrics.pairwise import cosine_similarity

TERMINOS = {
    "RECHAZADO": "rechazo negado filtros knock-out capacidad endeudamiento apetito de riesgo",
    "SUJETO_VERIFICACION": "comité zona gris compensación pricing ajuste de tasa garantía",
    "APROBADO": "aprobación autónoma fábrica de crédito dentro de apetito",
}


class BaseConocimiento:
    def __init__(self, directorio: str | Path):
        self.pasajes: list[dict] = []
        for archivo in sorted(Path(directorio).glob("*.md")):
            texto = archivo.read_text(encoding="utf-8")
            documento = re.search(r"^# (.+)$", texto, re.M)
            for bloque in re.split(r"^## ", texto, flags=re.M)[1:]:
                titulo, _, cuerpo = bloque.partition("\n")
                self.pasajes.append({
                    "fuente": archivo.name,
                    "documento": documento.group(1).strip() if documento else archivo.stem,
                    "titulo": titulo.strip(),
                    "texto": " ".join(cuerpo.split()),
                })
        if not self.pasajes:
            raise FileNotFoundError(f"La base de conocimiento {directorio} no tiene pasajes")
        self.vectorizador = TfidfVectorizer(strip_accents="unicode", lowercase=True, ngram_range=(1, 2), sublinear_tf=True)
        self.matriz = self.vectorizador.fit_transform(f"{p['titulo']} {p['texto']}" for p in self.pasajes)

    def buscar(self, consulta: str, k: int = 3) -> list[dict]:
        sim = cosine_similarity(self.vectorizador.transform([consulta]), self.matriz)[0]
        orden = sim.argsort()[::-1][:k]
        return [dict(self.pasajes[i], similitud=round(float(sim[i]), 4)) for i in orden if sim[i] > 0]

    def explicar(self, dictamen: str, motivo: str = "", factores: list[dict] | None = None, k: int = 3) -> dict:
        factores = factores or []
        suben = [f for f in factores if float(f.get("aporte", 0)) > 0][:3]
        bajan = [f for f in factores if float(f.get("aporte", 0)) < 0][:2]
        consulta = " ".join([TERMINOS.get(dictamen, ""), motivo] + [str(f.get("factor", "")) for f in suben + bajan])
        fuentes = self.buscar(consulta, k)
        partes = [f"Dictamen {dictamen.replace('_', ' ').lower()}."]
        if motivo:
            partes.append(motivo.rstrip(".") + ".")
        if suben:
            partes.append("Lo que más eleva el riesgo: " + _lista(suben) + ".")
        if bajan:
            partes.append("Lo que lo reduce: " + _lista(bajan) + ".")
        for p in fuentes[:2]:
            partes.append(f"Política aplicable ({p['documento']}, «{p['titulo']}»): {_primera_oracion(p['texto'])}")
        return {"explicacion": " ".join(partes), "fuentes": fuentes}


def _lista(fs: list[dict]) -> str:
    return "; ".join(f"{f.get('factor')} ({f.get('valor')})" if f.get("valor") not in (None, "") else str(f.get("factor")) for f in fs)


def _primera_oracion(texto: str) -> str:
    m = re.match(r"(.+?[.:;])(\s|$)", texto)
    return (m.group(1) if m else texto[:240]).strip()

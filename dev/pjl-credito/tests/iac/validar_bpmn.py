"""Valida iac/bpmn/proceso-credito-pjl.bpmn contra BPMN 2.0 (estructura) y contra el catálogo de Oracle.

Comprueba: XML bien formado con los espacios de nombres BPMN 2.0; ids únicos; cada sequenceFlow apunta a nodos
existentes y coincide con incoming/outgoing; las compuertas exclusivas tienen ≥ 2 salidas, todas con condición;
cada subetapa de tb_subetapa aparece exactamente una vez como tarea; todo nodo es alcanzable desde el inicio y
llega a un fin; el mensaje DatosConsolidados existe; hay forma y arista DI para cada elemento.
Uso: python3 -I tests/iac/validar_bpmn.py   (código de salida 1 si algo falla)
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")
RAIZ = Path(__file__).resolve().parents[2]
NS = {"bpmn": "http://www.omg.org/spec/BPMN/20100524/MODEL", "bpmndi": "http://www.omg.org/spec/BPMN/20100524/DI",
      "pjl": "https://pjl-credito.coop/bpmn/1.0"}
B = "{%s}" % NS["bpmn"]
fallas = []


def ok(cond, que):
    print(("[OK ] " if cond else "[FALLA] ") + que)
    if not cond:
        fallas.append(que)


arbol = ET.parse(RAIZ / "iac" / "bpmn" / "proceso-credito-pjl.bpmn")
raiz = arbol.getroot()
ok(raiz.tag == B + "definitions", "raíz bpmn:definitions con el espacio de nombres BPMN 2.0")
ids = [e.get("id") for e in raiz.iter() if e.get("id")]
ok(len(ids) == len(set(ids)), f"{len(ids)} ids únicos")

cat = (RAIZ / "database" / "02_catalogos.sql").read_text(encoding="utf-8")
subetapas = set(re.findall(r"INSERT INTO tb_subetapa \([^)]*\) VALUES \('(\d\.\d)'", cat))
en_bpmn = [s.get("codigo") for s in raiz.iter("{%s}subetapa" % NS["pjl"])]
ok(sorted(en_bpmn) == sorted(subetapas), f"las {len(subetapas)} subetapas de tb_subetapa aparecen una vez cada una como tarea")

formas = {s.get("bpmnElement") for s in raiz.iter("{%s}BPMNShape" % NS["bpmndi"])}
aristas = {s.get("bpmnElement") for s in raiz.iter("{%s}BPMNEdge" % NS["bpmndi"])}
ok(raiz.find("bpmn:message[@name='ec.coop.pjl.credito.DatosConsolidados.v1']", NS) is not None, "mensaje DatosConsolidados.v1 (contrato evento-sobre)")

for proc in raiz.findall("bpmn:process", NS):
    pid = proc.get("id")
    nodos = {e.get("id"): e for e in proc if e.tag != B + "sequenceFlow" and e.get("id")}
    flujos = {f.get("id"): f for f in proc.findall("bpmn:sequenceFlow", NS)}
    ok(all(f.get("sourceRef") in nodos and f.get("targetRef") in nodos for f in flujos.values()), f"{pid}: los flujos unen nodos existentes")
    coherente = all(
        {i.text for i in n.findall("bpmn:incoming", NS)} == {k for k, f in flujos.items() if f.get("targetRef") == nid} and
        {o.text for o in n.findall("bpmn:outgoing", NS)} == {k for k, f in flujos.items() if f.get("sourceRef") == nid}
        for nid, n in nodos.items())
    ok(coherente, f"{pid}: incoming/outgoing coinciden con los sequenceFlow")
    for gid, g in nodos.items():
        if g.tag == B + "exclusiveGateway":
            salidas = [f for f in flujos.values() if f.get("sourceRef") == gid]
            ok(len(salidas) >= 2 and all(f.find("bpmn:conditionExpression", NS) is not None for f in salidas),
               f"{pid}: compuerta {gid} con {len(salidas)} salidas condicionadas")
    inicios = [k for k, n in nodos.items() if n.tag == B + "startEvent"]
    fines = {k for k, n in nodos.items() if n.tag == B + "endEvent"}
    ok(len(inicios) == 1 and fines, f"{pid}: un inicio y {len(fines)} fin(es)")
    vistos, pila = set(), list(inicios)
    while pila:
        x = pila.pop()
        if x not in vistos:
            vistos.add(x)
            pila += [f.get("targetRef") for f in flujos.values() if f.get("sourceRef") == x]
    ok(vistos == set(nodos), f"{pid}: los {len(nodos)} nodos son alcanzables desde el inicio")
    sin_salida = [k for k, n in nodos.items() if k not in fines and not any(f.get("sourceRef") == k for f in flujos.values())]
    ok(not sin_salida, f"{pid}: ningún nodo queda sin salida salvo los fines")
    ok(set(nodos) <= formas and set(flujos) <= aristas, f"{pid}: forma o arista DI para cada elemento")

print(f"{'BPMN válido' if not fallas else f'{len(fallas)} falla(s)'}")
sys.exit(1 if fallas else 0)

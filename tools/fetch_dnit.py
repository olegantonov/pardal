"""Baixa a planilha do PNCV (Plano Nacional de Controle de Velocidade) do DNIT.

O DNIT é a fonte oficial de COORDENADA das rodovias federais. Traz
`Coordenadas (Lat/Long)`, `Rodovia`, `Km` e `Município` — mas não traz a
velocidade fiscalizada, que vem do INMETRO.

Usa a API CKAN para descobrir o recurso mais recente em vez de fixar uma URL,
porque o DNIT publica um arquivo novo por semestre com nome diferente.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys
import urllib.request

CKAN = (
    "https://servicos.dnit.gov.br/dadosabertos/api/3/action/"
    "package_show?id=controle-de-velocidade"
)


def recurso_mais_recente() -> tuple[str, str]:
    """Devolve (url, nome) do recurso XLSX/CSV mais novo do dataset."""
    req = urllib.request.Request(
        CKAN, headers={"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"}
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        pacote = json.loads(resp.read().decode("utf-8"))

    candidatos = []
    for rec in pacote["result"]["resources"]:
        formato = (rec.get("format") or "").upper()
        if formato not in ("XLSX", "CSV"):
            continue
        quando = rec.get("last_modified") or rec.get("created") or ""
        candidatos.append((quando, rec["url"], rec.get("name", "")))

    if not candidatos:
        raise SystemExit("nenhum recurso XLSX/CSV no dataset do DNIT")
    candidatos.sort(reverse=True)
    _, url, nome = candidatos[0]
    return url, nome


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cache", default="cache")
    p.add_argument("--forcar", action="store_true")
    args = p.parse_args()

    cache = pathlib.Path(args.cache)
    cache.mkdir(parents=True, exist_ok=True)

    url, nome = recurso_mais_recente()
    extensao = ".xlsx" if url.lower().endswith(".xlsx") else ".csv"
    destino = cache / f"dnit_pncv{extensao}"
    meta = cache / "dnit_pncv.meta.json"

    if destino.exists() and not args.forcar:
        print(f"cache: {destino} ({destino.stat().st_size} bytes)")
        return

    print(f"DNIT: baixando '{nome}'", file=sys.stderr)
    req = urllib.request.Request(
        url, headers={"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"}
    )
    with urllib.request.urlopen(req, timeout=300) as resp:
        destino.write_bytes(resp.read())

    meta.write_text(json.dumps({"url": url, "nome": nome}, ensure_ascii=False), "utf-8")
    print(f"DNIT: {destino} ({destino.stat().st_size} bytes) — {nome}")


if __name__ == "__main__":
    main()

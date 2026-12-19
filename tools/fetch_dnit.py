"""Baixa a planilha do PNCV (Plano Nacional de Controle de Velocidade) do DNIT.

O DNIT é a fonte oficial de COORDENADA das rodovias federais. Traz
`Coordenadas (Lat/Long)`, `Rodovia`, `Km` e `Município` — mas não traz a
velocidade fiscalizada, que vem do INMETRO.

Usa a API CKAN para descobrir o recurso mais recente em vez de fixar uma URL,
porque o DNIT publica um arquivo novo por semestre com nome diferente.
"""
from __future__ import annotations

import argparse
import http.client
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


def baixar(url: str, timeout: int) -> bytes:
    req = urllib.request.Request(
        url, headers={"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"}
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def da_reserva(base: str) -> tuple[bytes, dict]:
    """Baixa a última planilha guardada (release `fonte-dnit`).

    O portal de dados abertos do DNIT já passou meses fora do ar. Como o DNIT
    publica uma planilha por semestre, a cópia guardada costuma ser a mesma que
    está em vigor.
    """
    base = base.rstrip("/") + "/"
    guardado = json.loads(baixar(base + "dnit_pncv.meta.json", 120).decode("utf-8"))
    return baixar(base + guardado["arquivo"], 300), guardado


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cache", default="cache")
    p.add_argument("--forcar", action="store_true")
    p.add_argument(
        "--reserva",
        help="URL base da cópia guardada (dnit_pncv.meta.json e o arquivo que "
        "ele indica), usada se o DNIT não responder",
    )
    args = p.parse_args()

    cache = pathlib.Path(args.cache)
    cache.mkdir(parents=True, exist_ok=True)
    meta = cache / "dnit_pncv.meta.json"

    existentes = [cache / f"dnit_pncv{ext}" for ext in (".xlsx", ".csv")]
    existentes = [a for a in existentes if a.exists()]
    if existentes and not args.forcar:
        print(f"cache: {existentes[0]} ({existentes[0].stat().st_size} bytes)")
        return

    try:
        url, nome = recurso_mais_recente()
        print(f"DNIT: baixando '{nome}'", file=sys.stderr)
        conteudo = baixar(url, 300)
        reserva = False
    except (OSError, ValueError, KeyError, http.client.HTTPException) as erro:
        if not args.reserva:
            raise
        print(f"DNIT indisponível ({erro}); usando a cópia guardada", file=sys.stderr)
        conteudo, guardado = da_reserva(args.reserva)
        url, nome = guardado["url"], guardado["nome"]
        reserva = True

    extensao = ".xlsx" if url.lower().endswith(".xlsx") else ".csv"
    destino = cache / f"dnit_pncv{extensao}"
    destino.write_bytes(conteudo)
    meta.write_text(
        json.dumps(
            {"url": url, "nome": nome, "arquivo": destino.name, "reserva": reserva},
            ensure_ascii=False,
        ),
        "utf-8",
    )
    origem = "cópia guardada" if reserva else "DNIT"
    print(f"{origem}: {destino} ({destino.stat().st_size} bytes) — {nome}")


if __name__ == "__main__":
    main()

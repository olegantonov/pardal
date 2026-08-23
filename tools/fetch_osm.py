"""Baixa os radares do OpenStreetMap via Overpass.

O OSM é a fonte de GEOMETRIA do banco: é a única das três que tem
latitude/longitude de radar urbano. Traz também `maxspeed` em ~89% dos nós,
que é o limite usado quando o INMETRO não casa.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import sys
import time
import urllib.error
import urllib.request

ESPELHOS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
]

CONSULTA = """
[out:json][timeout:600];
area["ISO3166-1"="BR"][admin_level=2]->.br;
(
  node["highway"="speed_camera"](area.br);
  node["enforcement"="maxspeed"](area.br);
)->.radares;
(
  .radares;
  way(bn.radares);
  rel(bn.radares)["type"="enforcement"];
);
out body;
>;
out skel qt;
"""


def baixar(destino: pathlib.Path, tentativas: int = 3) -> dict:
    ultimo_erro: Exception | None = None
    for tentativa in range(tentativas):
        espelho = ESPELHOS[tentativa % len(ESPELHOS)]
        print(f"  Overpass: {espelho} (tentativa {tentativa + 1})", file=sys.stderr)
        try:
            req = urllib.request.Request(
                espelho,
                data=CONSULTA.encode("utf-8"),
                headers={"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"},
            )
            with urllib.request.urlopen(req, timeout=900) as resp:
                dados = json.loads(resp.read().decode("utf-8"))
            destino.write_text(json.dumps(dados), encoding="utf-8")
            return dados
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as erro:
            ultimo_erro = erro
            print(f"    falhou: {erro}", file=sys.stderr)
            # Overpass devolve 429/504 sob carga; esperar ajuda de verdade.
            time.sleep(30 * (tentativa + 1))
    raise SystemExit(f"Overpass falhou em {tentativas} tentativas: {ultimo_erro}")


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cache", default="cache", help="diretório de cache")
    p.add_argument("--forcar", action="store_true", help="rebaixa mesmo com cache")
    args = p.parse_args()

    cache = pathlib.Path(args.cache)
    cache.mkdir(parents=True, exist_ok=True)
    destino = cache / "osm.json"

    if destino.exists() and not args.forcar:
        dados = json.loads(destino.read_text(encoding="utf-8"))
        print(f"cache: {len(dados['elements'])} elementos em {destino}")
        return

    dados = baixar(destino)
    print(f"OSM: {len(dados['elements'])} elementos salvos em {destino}")


if __name__ == "__main__":
    main()

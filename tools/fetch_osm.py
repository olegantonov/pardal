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
    raise RuntimeError(f"Overpass falhou em {tentativas} tentativas: {ultimo_erro}")


def da_reserva(base: str, destino: pathlib.Path) -> dict:
    """Baixa a última consulta guardada (release `fonte-osm`).

    O Overpass é um serviço voluntário e às vezes fica fora do ar. Com a cópia
    guardada a rodada segue; a geometria fica com a data da última consulta
    que deu certo.
    """
    url = base.rstrip("/") + "/osm.json"
    req = urllib.request.Request(
        url, headers={"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"}
    )
    with urllib.request.urlopen(req, timeout=300) as resp:
        conteudo = resp.read()
    dados = json.loads(conteudo.decode("utf-8"))
    destino.write_bytes(conteudo)
    return dados


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cache", default="cache", help="diretório de cache")
    p.add_argument("--forcar", action="store_true", help="rebaixa mesmo com cache")
    p.add_argument(
        "--reserva",
        help="URL base da cópia guardada, usada se o Overpass não responder",
    )
    args = p.parse_args()

    cache = pathlib.Path(args.cache)
    cache.mkdir(parents=True, exist_ok=True)
    destino = cache / "osm.json"

    if destino.exists() and not args.forcar:
        dados = json.loads(destino.read_text(encoding="utf-8"))
        print(f"cache: {len(dados['elements'])} elementos em {destino}")
        return

    try:
        dados = baixar(destino)
        reserva = False
    except RuntimeError as erro:
        if not args.reserva:
            raise SystemExit(str(erro)) from erro
        print(f"{erro}; usando a cópia guardada", file=sys.stderr)
        dados = da_reserva(args.reserva, destino)
        reserva = True

    carimbo = dados.get("osm3s", {}).get("timestamp_osm_base", "")
    (cache / "osm.meta.json").write_text(
        json.dumps({"reserva": reserva, "carimbo": carimbo}, ensure_ascii=False),
        encoding="utf-8",
    )
    origem = "cópia guardada" if reserva else "Overpass"
    print(f"OSM ({origem}, base de {carimbo}): {len(dados['elements'])} elementos salvos em {destino}")


if __name__ == "__main__":
    main()

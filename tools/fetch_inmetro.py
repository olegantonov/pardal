"""Baixa os XMLs de medidores de velocidade do PSIE/INMETRO, um por UF.

O INMETRO é a fonte oficial de VELOCIDADE: cada medidor traz
`VelocidadeNominal`, `Sentido`, `TipoMedidor` e — o que nenhum app de radar
mostra — `UltimoResultado` e `DataValidade` da aferição metrológica. Radar com
aferição vencida ou reprovada não pode multar.

Não traz coordenada, só `LocalVerificacao` em texto livre.

Duas armadilhas conhecidas:
  - `DF/medidores.xml` responde 404. Não é buraco de cobertura: a metrologia do
    Distrito Federal é feita pelo IPEM-GO, então os radares do DF estão dentro
    do arquivo de GO.
  - O robots.txt do psie.inmetro.gov.br pede `Crawl-delay: 120`. O padrão aqui
    respeita isso; o CI roda uma vez por mês e pode esperar.
"""
from __future__ import annotations

import argparse
import pathlib
import sys
import time
import urllib.error
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from fontes import UFS  # noqa: E402

URL = "https://psie.inmetro.gov.br/dados-abertos/{uf}/medidores.xml"


def baixar_uf(uf: str, destino: pathlib.Path) -> tuple[bool, str]:
    req = urllib.request.Request(
        URL.format(uf=uf),
        headers={"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"},
    )
    try:
        with urllib.request.urlopen(req, timeout=300) as resp:
            corpo = resp.read()
    except urllib.error.HTTPError as erro:
        if erro.code == 404:
            return False, "404 (sem arquivo publicado)"
        return False, f"HTTP {erro.code}"
    except (urllib.error.URLError, TimeoutError) as erro:
        return False, str(erro)

    # O PSIE devolve a página de erro em HTML com status 200 em alguns casos.
    if not corpo.lstrip().startswith(b"<?xml"):
        return False, "resposta não é XML"

    destino.write_bytes(corpo)
    return True, f"{len(corpo)} bytes"


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cache", default="cache")
    p.add_argument("--forcar", action="store_true")
    p.add_argument(
        "--espera",
        type=float,
        default=120.0,
        help="segundos entre requisições (padrão respeita o Crawl-delay do robots.txt)",
    )
    args = p.parse_args()

    cache = pathlib.Path(args.cache) / "inmetro"
    cache.mkdir(parents=True, exist_ok=True)

    ok, faltando = 0, []
    for i, uf in enumerate(UFS):
        destino = cache / f"{uf}.xml"
        if destino.exists() and not args.forcar:
            print(f"  {uf}: cache ({destino.stat().st_size} bytes)")
            ok += 1
            continue

        if i > 0:
            time.sleep(args.espera)

        sucesso, detalhe = baixar_uf(uf, destino)
        print(f"  {uf}: {'ok' if sucesso else 'FALHOU'} — {detalhe}", flush=True)
        if sucesso:
            ok += 1
        else:
            faltando.append(uf)

    print(f"\nINMETRO: {ok}/{len(UFS)} UFs")
    if faltando:
        print(f"sem arquivo: {', '.join(faltando)}")


if __name__ == "__main__":
    main()

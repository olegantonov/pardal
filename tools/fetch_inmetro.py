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

O PSIE não aceita conexões vindas do GitHub Actions. Com `--reserva`,
a UF que não vier do site sai da release `fonte-inmetro`, que guarda o último
XML baixado de cada UF. Se duas requisições seguidas ficarem sem resposta, o
script para de tentar o site e usa a cópia guardada nas UFs que faltam.
"""
from __future__ import annotations

import argparse
import http.client
import json
import pathlib
import sys
import time
import urllib.error
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from fontes import UFS  # noqa: E402

URL = "https://psie.inmetro.gov.br/dados-abertos/{uf}/medidores.xml"
AGENTE = {"User-Agent": "pardal/1.0 (github.com/olegantonov/pardal)"}


class SemResposta(Exception):
    """O site não respondeu (rede ou tempo esgotado). 404 e HTML de erro não entram aqui."""


def baixar_uf(uf: str, destino: pathlib.Path, timeout: float) -> tuple[bool, str]:
    req = urllib.request.Request(URL.format(uf=uf), headers=AGENTE)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            corpo = resp.read()
    except urllib.error.HTTPError as erro:
        if erro.code == 404:
            return False, "404 (sem arquivo publicado)"
        return False, f"HTTP {erro.code}"
    except (urllib.error.URLError, TimeoutError, ConnectionError, http.client.HTTPException) as erro:
        raise SemResposta(str(erro)) from erro

    # O PSIE devolve a página de erro em HTML com status 200 em alguns casos.
    if not corpo.lstrip().startswith(b"<?xml"):
        return False, "resposta não é XML"

    destino.write_bytes(corpo)
    return True, f"{len(corpo)} bytes"


def da_reserva(base: str, nome: str) -> bytes | None:
    """Baixa um arquivo da release `fonte-inmetro`. Devolve None se não houver."""
    req = urllib.request.Request(base.rstrip("/") + "/" + nome, headers=AGENTE)
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            return resp.read()
    except urllib.error.HTTPError as erro:
        if erro.code == 404:
            return None
        print(f"  cópia guardada indisponível ({nome}): HTTP {erro.code}", flush=True)
        return None
    except (urllib.error.URLError, TimeoutError, ConnectionError, http.client.HTTPException) as erro:
        print(f"  cópia guardada indisponível ({nome}): {erro}", flush=True)
        return None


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
    p.add_argument(
        "--timeout",
        type=float,
        default=120.0,
        help="segundos de espera por resposta em cada requisição",
    )
    p.add_argument(
        "--reserva",
        help="URL base da cópia guardada, usada para a UF que não vier do site",
    )
    args = p.parse_args()

    raiz = pathlib.Path(args.cache)
    cache = raiz / "inmetro"
    cache.mkdir(parents=True, exist_ok=True)

    carimbos: dict[str, str] = {}
    sem_arquivo: set[str] = set()  # UFs para as quais o site responde 404
    if args.reserva:
        bruto = da_reserva(args.reserva, "inmetro.meta.json")
        if bruto:
            meta = json.loads(bruto.decode("utf-8"))
            carimbos = meta.get("carimbos", {})
            sem_arquivo = set(meta.get("sem_arquivo", []))

    do_cache, ao_vivo, da_copia, faltando, sem_fonte = [], [], [], [], []
    sem_resposta_seguidas = 0
    site_fora = False
    ja_pediu = False
    for uf in UFS:
        destino = cache / f"{uf}.xml"
        if destino.exists() and not args.forcar:
            print(f"  {uf}: cache ({destino.stat().st_size} bytes)")
            do_cache.append(uf)
            continue

        if not site_fora:
            if ja_pediu:
                time.sleep(args.espera)
            ja_pediu = True
            try:
                sucesso, detalhe = baixar_uf(uf, destino, args.timeout)
                sem_resposta_seguidas = 0
            except SemResposta as erro:
                sucesso, detalhe = False, f"sem resposta ({erro})"
                sem_resposta_seguidas += 1
                # Duas falhas de rede seguidas: o site não está aceitando
                # esta máquina. Esperar mais só estoura o tempo da rodada.
                if sem_resposta_seguidas >= 2:
                    site_fora = True
            print(f"  {uf}: {'ok' if sucesso else 'FALHOU'} — {detalhe}", flush=True)
            if site_fora:
                print("  o PSIE não respondeu; as UFs restantes não serão pedidas ao site", flush=True)
            if sucesso:
                ao_vivo.append(uf)
                continue
            if detalhe.startswith("404"):
                # Não é falha: DF não tem arquivo próprio (ver docstring).
                faltando.append(uf)
                continue

        corpo = da_reserva(args.reserva, f"{uf}.xml") if args.reserva else None
        if corpo and corpo.lstrip().startswith(b"<?xml"):
            destino.write_bytes(corpo)
            da_copia.append(uf)
            quando = carimbos.get(uf, "data desconhecida")
            print(f"  {uf}: cópia guardada ({len(corpo)} bytes, de {quando})", flush=True)
        elif uf in sem_arquivo:
            # O site já respondeu 404 para esta UF numa rodada anterior.
            faltando.append(uf)
        else:
            sem_fonte.append(uf)

    (raiz / "inmetro.meta.json").write_text(
        json.dumps(
            {
                "ao_vivo": ao_vivo,
                "reserva": da_copia,
                "cache": do_cache,
                "faltando": faltando,
                "sem_fonte": sem_fonte,
                "carimbos_reserva": {uf: carimbos.get(uf, "") for uf in da_copia},
            },
            ensure_ascii=False,
        ),
        encoding="utf-8",
    )

    ok = len(ao_vivo) + len(da_copia) + len(do_cache)
    print(
        f"\nINMETRO: {ok}/{len(UFS)} UFs ({len(ao_vivo)} do site, "
        f"{len(da_copia)} da cópia guardada, {len(do_cache)} do cache)"
    )
    if faltando:
        print(f"sem arquivo publicado: {', '.join(faltando)}")
    if sem_fonte:
        # Publicar sem essas UFs apagaria a aferição delas do app. Melhor
        # manter o banco anterior até a próxima rodada.
        raise SystemExit(
            f"INMETRO: {', '.join(sem_fonte)} não veio do site nem da cópia "
            "guardada; a rodada para aqui para não publicar um banco incompleto."
        )
    if ok == 0:
        raise SystemExit("INMETRO: nenhuma UF disponível; a rodada para aqui.")


if __name__ == "__main__":
    main()

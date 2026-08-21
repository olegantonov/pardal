"""Gera os WAVs de aviso do app.

São dois arquivos e nada mais: `bip.wav` (agudo, situação normal) e
`bip_grave.wav` (você está acima do limite). O número de repetições é decidido
em tempo de execução pelo AlertPlayer, então não é preciso um arquivo por nível.

Script no repositório em vez de binário opaco: dá para auditar e regerar.
"""
from __future__ import annotations

import argparse
import math
import pathlib
import struct
import wave

TAXA = 44100


def envelope(i: int, total: int, ataque: float = 0.008, queda: float = 0.05) -> float:
    """Rampa de entrada e saída, para o bipe não estalar nos alto-falantes."""
    t = i / TAXA
    restante = (total - i) / TAXA
    return min(1.0, t / ataque, restante / queda)


def bip(frequencia: float, duracao: float, harmonico: float = 0.0) -> bytes:
    total = int(TAXA * duracao)
    quadros = bytearray()
    for i in range(total):
        t = i / TAXA
        onda = math.sin(2 * math.pi * frequencia * t)
        if harmonico:
            onda += harmonico * math.sin(2 * math.pi * frequencia * 2 * t)
        amostra = onda / (1 + harmonico) * envelope(i, total) * 0.85
        quadros += struct.pack("<h", int(max(-1.0, min(1.0, amostra)) * 32767))
    return bytes(quadros)


def escreve(caminho: pathlib.Path, dados: bytes) -> None:
    with wave.open(str(caminho), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(TAXA)
        w.writeframes(dados)
    print(f"  {caminho.name}: {len(dados) // 2} amostras, {caminho.stat().st_size} bytes")


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--saida", default="app/src/main/res/raw")
    args = p.parse_args()

    saida = pathlib.Path(args.saida)
    saida.mkdir(parents=True, exist_ok=True)

    # 1000 Hz corta bem o ruído de estrada sem ser estridente.
    escreve(saida / "bip.wav", bip(1000.0, 0.13))
    # Grave com harmônico: soa mais "áspero", lê como advertência.
    escreve(saida / "bip_grave.wav", bip(420.0, 0.20, harmonico=0.45))


if __name__ == "__main__":
    main()

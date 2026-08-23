"""Definições compartilhadas pelos coletores e pelo build do banco."""
from __future__ import annotations

import math
import re
import unicodedata
from dataclasses import dataclass, field

UFS = [
    "AC", "AL", "AP", "AM", "BA", "CE", "DF", "ES", "GO", "MA", "MT", "MS",
    "MG", "PA", "PB", "PR", "PE", "PI", "RJ", "RN", "RS", "RO", "RR", "SC",
    "SP", "SE", "TO",
]

# Tipos normalizados de radar usados no banco final.
TIPO_FIXO = "fixo"
TIPO_LOMBADA = "lombada"
TIPO_SEMAFORO = "semaforo"
TIPO_MOVEL = "movel"

LIMITE_DESCONHECIDO = 0
SENTIDO_DESCONHECIDO = -1
EIXO_DESCONHECIDO = -1


@dataclass
class Radar:
    """Um radar já normalizado, pronto para virar linha do CSV."""

    id: str
    lat: float
    lon: float
    limite: int = LIMITE_DESCONHECIDO
    sentido: int = SENTIDO_DESCONHECIDO
    tipo: str = TIPO_FIXO
    fonte: str = ""
    validade: str = ""
    # Orientação da via em 0..179, sem distinguir as duas mãos.
    eixo: int = EIXO_DESCONHECIDO
    # Campos auxiliares que não vão para o CSV, só ajudam no cruzamento.
    uf: str = ""
    municipio: str = ""
    br: str = ""
    km: float | None = None
    fontes: set[str] = field(default_factory=set)


def sem_acento(texto: str) -> str:
    nfkd = unicodedata.normalize("NFKD", texto or "")
    return "".join(c for c in nfkd if not unicodedata.combining(c))


def normaliza(texto: str) -> str:
    """Caixa alta, sem acento, espaços colapsados."""
    return re.sub(r"\s+", " ", sem_acento(texto or "").upper()).strip()


def haversine(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Distância em metros entre dois pontos."""
    r = 6371008.8
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


_RE_BR = re.compile(r"\bBR[\s\-\.]?(\d{3})\b", re.I)
# Aceita "KM 122,11", "KM 410+234M", "KM410.25", "K M 12"
_RE_KM = re.compile(
    r"\bKM\s*[\.:]?\s*(\d{1,4})(?:[,\.](\d{1,3}))?(?:\s*\+\s*(\d{1,3})\s*M)?", re.I
)


def extrai_br(texto: str) -> str:
    """Devolve o número da BR ('364') ou string vazia."""
    m = _RE_BR.search(sem_acento(texto or ""))
    return m.group(1) if m else ""


def extrai_km(texto: str) -> float | None:
    """Interpreta o km de um endereço textual do INMETRO/DNIT.

    'BR 364 KM 124,4'      -> 124.4
    'GO-210, KM 410+234M'  -> 410.234
    'BR 060 KM  181,000'   -> 181.0
    """
    m = _RE_KM.search(sem_acento(texto or ""))
    if not m:
        return None
    inteiro = int(m.group(1))
    fracao = 0.0
    if m.group(2):
        # ",4" vale 0,4 km; ",25" vale 0,25 km; ",000" vale 0,0 km.
        fracao = float("0." + m.group(2))
    elif m.group(3):
        # "+234M" são 234 metros.
        fracao = int(m.group(3)) / 1000.0
    return round(inteiro + fracao, 3)

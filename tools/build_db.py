"""Funde OSM + DNIT + INMETRO no banco que o app consome.

Estratégia, e o porquê de cada peça:

  OSM     dá a GEOMETRIA. É a única fonte com lat/lon de radar urbano.
  DNIT    dá a coordenada OFICIAL das rodovias federais.
  INMETRO dá a VELOCIDADE oficial, o sentido e a validade da aferição, mas só
          tem endereço em texto — por isso só casa onde o texto é estruturado,
          que é o eixo BR + km.

O cruzamento urbano (INMETRO x OSM por nome de via) fica para a v2: o endereço
livre do INMETRO exige casamento textual e tem taxa de erro alta demais para
entrar sem validação.

Saídas: radares.csv.gz, manifest.json e relatorio.md.
"""
from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import io
import json
import math
import pathlib
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from datetime import date, datetime

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from fontes import (  # noqa: E402
    EIXO_DESCONHECIDO,
    LIMITE_DESCONHECIDO,
    SENTIDO_DESCONHECIDO,
    TIPO_FIXO,
    TIPO_LOMBADA,
    TIPO_MOVEL,
    TIPO_SEMAFORO,
    Radar,
    extrai_br,
    extrai_km,
    haversine,
    normaliza,
)

# Radares mais próximos que isso são considerados o mesmo equipamento.
RAIO_DEDUPE_M = 60.0
# Tolerância no casamento DNIT x INMETRO por quilometragem.
TOLERANCIA_KM = 0.15
CABECALHO = [
    "id", "lat", "lon", "limite", "sentido", "tipo", "fonte", "validade", "eixo"
]
_VIAS_NAO_MOTORIZADAS = {
    "bridleway",
    "corridor",
    "cycleway",
    "footway",
    "path",
    "pedestrian",
    "platform",
    "steps",
}


# --------------------------------------------------------------------------
# OSM
# --------------------------------------------------------------------------

def _limite_osm(tags: dict) -> int:
    bruto = tags.get("maxspeed") or tags.get("maxspeed:advisory") or ""
    m = re.search(r"\d+", str(bruto))
    if not m:
        return LIMITE_DESCONHECIDO
    valor = int(m.group())
    # "30 mph" aparece raramente em dados importados errados.
    if "mph" in str(bruto).lower():
        valor = round(valor * 1.60934)
    return valor if 10 <= valor <= 140 else LIMITE_DESCONHECIDO


def _tipo_osm(tags: dict) -> str:
    if tags.get("enforcement") == "traffic_signals" or tags.get("highway") == "traffic_signals":
        return TIPO_SEMAFORO
    if tags.get("traffic_calming") in ("bump", "hump", "table"):
        return TIPO_LOMBADA
    if tags.get("speed_camera") == "mobile" or tags.get("mobile") == "yes":
        return TIPO_MOVEL
    return TIPO_FIXO


def _sentido_osm(tags: dict) -> int:
    bruto = tags.get("direction") or tags.get("camera:direction") or ""
    cardeais = {
        "N": 0, "NE": 45, "E": 90, "SE": 135,
        "S": 180, "SW": 225, "W": 270, "NW": 315,
    }
    chave = str(bruto).strip().upper()
    if chave in cardeais:
        return cardeais[chave]
    m = re.fullmatch(r"\s*(\d{1,3})(\.\d+)?\s*", str(bruto))
    if m and 0 <= int(m.group(1)) <= 359:
        return int(m.group(1))
    return SENTIDO_DESCONHECIDO


def _rumo(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def _diferenca_angular(a: float, b: float) -> float:
    diferenca = abs((a - b) % 360.0)
    return 360.0 - diferenca if diferenca > 180.0 else diferenca


def _diferenca_eixo(a: float, b: float) -> float:
    diferenca = abs((a - b) % 180.0)
    return 180.0 - diferenca if diferenca > 90.0 else diferenca


def _media_rumos(rumos: list[float], tolerancia: float = 30.0) -> int:
    if not rumos:
        return SENTIDO_DESCONHECIDO
    x = sum(math.cos(math.radians(r)) for r in rumos)
    y = sum(math.sin(math.radians(r)) for r in rumos)
    if math.hypot(x, y) < 0.5:
        return SENTIDO_DESCONHECIDO
    media = (math.degrees(math.atan2(y, x)) + 360.0) % 360.0
    if any(_diferenca_angular(media, r) > tolerancia for r in rumos):
        return SENTIDO_DESCONHECIDO
    return round(media) % 360


def _media_eixos(eixos: list[float], tolerancia: float = 30.0) -> int:
    if not eixos:
        return EIXO_DESCONHECIDO
    x = sum(math.cos(math.radians(2 * e)) for e in eixos)
    y = sum(math.sin(math.radians(2 * e)) for e in eixos)
    if math.hypot(x, y) < 0.5:
        return EIXO_DESCONHECIDO
    media = (math.degrees(math.atan2(y, x)) / 2.0) % 180.0
    if any(_diferenca_eixo(media, e) > tolerancia for e in eixos):
        return EIXO_DESCONHECIDO
    return round(media) % 180


def _rumo_via_no(via: dict, no_id: int, nos: dict[int, tuple[float, float]]) -> float | None:
    referencias = via.get("nodes", [])
    try:
        i = referencias.index(no_id)
    except ValueError:
        return None

    if len(referencias) < 2:
        return None
    anterior = referencias[i - 1] if i > 0 else referencias[i]
    seguinte = referencias[i + 1] if i + 1 < len(referencias) else referencias[i]
    if anterior == seguinte or anterior not in nos or seguinte not in nos:
        return None
    lat1, lon1 = nos[anterior]
    lat2, lon2 = nos[seguinte]
    return _rumo(lat1, lon1, lat2, lon2)


def _sentidos_relacoes(
    radar_id: int,
    radar_coord: tuple[float, float],
    relacoes: list[dict],
    nos: dict[int, tuple[float, float]],
    radar_esta_em_via: bool,
) -> list[float]:
    sentidos = []
    for relacao in relacoes:
        tags = relacao.get("tags", {})
        fiscalizacoes = {
            valor.strip() for valor in str(tags.get("enforcement", "")).split(";")
        }
        if tags.get("type") != "enforcement" or "maxspeed" not in fiscalizacoes:
            continue
        membros = relacao.get("members", [])
        if not any(
            m.get("type") == "node" and m.get("ref") == radar_id and
            m.get("role") == "device"
            for m in membros
        ):
            continue
        origens = [
            nos[m["ref"]] for m in membros
            if m.get("type") == "node" and m.get("role") == "from" and m.get("ref") in nos
        ]
        destinos = [
            nos[m["ref"]] for m in membros
            if m.get("type") == "node" and m.get("role") == "to" and m.get("ref") in nos
        ]
        if not destinos and radar_esta_em_via:
            destinos = [radar_coord]
        for origem in origens:
            for destino in destinos:
                if origem != destino:
                    sentidos.append(_rumo(*origem, *destino))
    return sentidos


def carrega_osm(caminho: pathlib.Path) -> list[Radar]:
    dados = json.loads(caminho.read_text(encoding="utf-8"))
    elementos = dados["elements"]
    nos = {
        el["id"]: (float(el["lat"]), float(el["lon"]))
        for el in elementos
        if el.get("type") == "node" and "lat" in el and "lon" in el
    }
    vias = [
        el for el in elementos
        if el.get("type") == "way" and
        el.get("tags", {}).get("highway") and
        el.get("tags", {}).get("highway") not in _VIAS_NAO_MOTORIZADAS
    ]
    vias_por_no: dict[int, list[dict]] = {}
    for via in vias:
        for no_id in via.get("nodes", []):
            vias_por_no.setdefault(no_id, []).append(via)
    relacoes_por_no: dict[int, list[dict]] = {}
    for relacao in (el for el in elementos if el.get("type") == "relation"):
        for membro in relacao.get("members", []):
            if membro.get("type") == "node":
                relacoes_por_no.setdefault(membro.get("ref"), []).append(relacao)

    radares = []
    for el in elementos:
        if el.get("type") != "node" or "lat" not in el:
            continue
        tags = el.get("tags", {})
        if tags.get("highway") != "speed_camera" and tags.get("enforcement") != "maxspeed":
            continue

        vias_e_rumos = [
            (via, rumo) for via in vias_por_no.get(el["id"], [])
            if (rumo := _rumo_via_no(via, el["id"], nos)) is not None
        ]
        eixo = _media_eixos([rumo % 180.0 for _, rumo in vias_e_rumos])

        sentido = _sentido_osm(tags)
        sentidos_relacoes = _sentidos_relacoes(
            el["id"],
            nos[el["id"]],
            relacoes_por_no.get(el["id"], []),
            nos,
            bool(vias_e_rumos),
        )
        sentido_relacao = _media_rumos(sentidos_relacoes)
        if sentido == SENTIDO_DESCONHECIDO and sentido_relacao != SENTIDO_DESCONHECIDO:
            sentido = sentido_relacao
        if eixo == EIXO_DESCONHECIDO and sentidos_relacoes:
            eixo = _media_eixos([rumo % 180.0 for rumo in sentidos_relacoes])

        if sentido == SENTIDO_DESCONHECIDO and eixo != EIXO_DESCONHECIDO:
            sentidos_mao_unica = []
            todas_mao_unica = bool(vias_e_rumos)
            for via, rumo in vias_e_rumos:
                oneway = str(via.get("tags", {}).get("oneway", "")).lower()
                if oneway in ("yes", "1", "true"):
                    sentidos_mao_unica.append(rumo)
                elif oneway == "-1":
                    sentidos_mao_unica.append((rumo + 180.0) % 360.0)
                else:
                    todas_mao_unica = False
            if todas_mao_unica:
                sentido = _media_rumos(sentidos_mao_unica)

        direcao_relativa = str(
            tags.get("direction") or tags.get("camera:direction") or ""
        ).strip().lower()
        if sentido == SENTIDO_DESCONHECIDO and len(vias_e_rumos) == 1:
            rumo_via = vias_e_rumos[0][1]
            if direcao_relativa == "forward":
                sentido = round(rumo_via) % 360
            elif direcao_relativa == "backward":
                sentido = round(rumo_via + 180.0) % 360

        # Se a fonte de maior precedência contradiz a geometria, manter as duas
        # criaria um filtro impossível de satisfazer. O sentido continua sendo
        # útil sozinho; o eixo ambíguo é que não pode calar um alerta.
        if sentido != SENTIDO_DESCONHECIDO and eixo != EIXO_DESCONHECIDO:
            if _diferenca_eixo(sentido, eixo) > 30.0:
                eixo = EIXO_DESCONHECIDO

        radares.append(
            Radar(
                id=f"osm-{el['id']}",
                lat=float(el["lat"]),
                lon=float(el["lon"]),
                limite=_limite_osm(tags),
                sentido=sentido,
                tipo=_tipo_osm(tags),
                fonte="osm",
                fontes={"osm"},
                eixo=eixo,
            )
        )
    return radares


# --------------------------------------------------------------------------
# DNIT
# --------------------------------------------------------------------------

def _coordenada_dnit(bruto: str) -> tuple[float, float] | None:
    """'-10,011852 / -67,773819' -> (-10.011852, -67.773819)."""
    if not bruto:
        return None
    partes = str(bruto).split("/")
    if len(partes) != 2:
        return None
    try:
        lat = float(partes[0].strip().replace(",", "."))
        lon = float(partes[1].strip().replace(",", "."))
    except ValueError:
        return None
    # Sanidade: o Brasil cabe nesta caixa.
    if not (-34.0 <= lat <= 6.0 and -74.0 <= lon <= -34.0):
        return None
    return lat, lon


def carrega_dnit(caminho: pathlib.Path) -> list[Radar]:
    import pandas as pd

    df = pd.read_excel(caminho) if caminho.suffix == ".xlsx" else pd.read_csv(caminho)
    colunas = {normaliza(str(c)): c for c in df.columns}

    def col(*nomes: str):
        for n in nomes:
            if n in colunas:
                return colunas[n]
        return None

    c_coord = col("COORDENADAS (LAT/LONG)", "COORDENADAS")
    c_uf, c_rod = col("UF"), col("RODOVIA")
    c_km, c_mun = col("KM"), col("MUNICIPIO")
    c_id = col("CODIGO IDENTIFICACAO", "CODIGO")
    c_tipo = col("TIPO")

    radares = []
    for i, linha in df.iterrows():
        coord = _coordenada_dnit(linha.get(c_coord) if c_coord else None)
        if not coord:
            continue
        lat, lon = coord
        try:
            km = float(str(linha.get(c_km)).replace(",", "."))
        except (TypeError, ValueError):
            km = None
        bruto_id = str(linha.get(c_id) or f"linha{i}").strip()
        br = re.sub(r"\D", "", str(linha.get(c_rod) or "")).zfill(3)
        radares.append(
            Radar(
                id=f"dnit-{bruto_id}",
                lat=lat,
                lon=lon,
                tipo=TIPO_FIXO,
                fonte="dnit",
                fontes={"dnit"},
                uf=str(linha.get(c_uf) or "").strip().upper(),
                municipio=normaliza(str(linha.get(c_mun) or "")),
                br=br if br != "000" else "",
                km=km,
            )
        )
    return radares


# --------------------------------------------------------------------------
# INMETRO
# --------------------------------------------------------------------------

_SENTIDO_INMETRO = {
    "NORTE/SUL": 180, "SUL/NORTE": 0, "LESTE/OESTE": 270, "OESTE/LESTE": 90,
    "NORTE": 0, "SUL": 180, "LESTE": 90, "OESTE": 270,
    "NORDESTE": 45, "SUDESTE": 135, "SUDOESTE": 225, "NOROESTE": 315,
}


def _sentido_inmetro(bruto: str) -> int:
    """CRESCENTE/DECRESCENTE dependem do sentido da rodovia, que não temos —
    só os cardeais viram graus."""
    return _SENTIDO_INMETRO.get(normaliza(bruto), SENTIDO_DESCONHECIDO)


def _tipo_inmetro(bruto: str) -> str:
    t = normaliza(bruto)
    if "MOVEL" in t or "PORTATIL" in t or "ESTATICO" in t:
        return TIPO_MOVEL
    return TIPO_FIXO


class MedidorInmetro:
    """Um registro do PSIE, ainda sem coordenada."""

    __slots__ = ("uf", "municipio", "local", "br", "km", "limite", "sentido",
                 "tipo", "validade", "resultado")

    def __init__(self, no: ET.Element):
        self.uf = (no.findtext("SiglaUf") or "").strip().upper()
        self.municipio = normaliza(no.findtext("Municipio") or "")
        self.local = no.findtext("LocalVerificacao") or ""
        self.br = extrai_br(self.local)
        self.km = extrai_km(self.local)
        self.tipo = _tipo_inmetro(no.findtext("TipoMedidor") or "")
        self.validade = _data_iso(no.findtext("DataValidade") or "")
        self.resultado = normaliza(no.findtext("UltimoResultado") or "")

        # Um medidor tem várias faixas; usa a menor velocidade fiscalizada,
        # que é a mais restritiva e a que interessa para o alerta.
        limites, sentidos = [], []
        for faixa in no.iter("Faixa"):
            try:
                v = int(faixa.findtext("VelocidadeNominal") or 0)
            except ValueError:
                v = 0
            if 10 <= v <= 140:
                limites.append(v)
            s = _sentido_inmetro(faixa.findtext("Sentido") or "")
            if s != SENTIDO_DESCONHECIDO:
                sentidos.append(s)
        self.limite = min(limites) if limites else LIMITE_DESCONHECIDO
        self.sentido = sentidos[0] if sentidos else SENTIDO_DESCONHECIDO


def _data_iso(bruto: str) -> str:
    """'02/07/2026' -> '2026-07-02'."""
    bruto = (bruto or "").strip()
    if not bruto:
        return ""
    try:
        return datetime.strptime(bruto, "%d/%m/%Y").date().isoformat()
    except ValueError:
        return ""


# O PSIE emite caracteres de controle escapados (&#x2; e afins) que são
# inválidos em XML 1.0 e derrubam o parser. Em SP isso custava os 9 mil
# medidores do estado inteiro por causa de dois registros.
_RE_CTRL_ESCAPADO = re.compile(
    r"&#x?0*(?:[0-8]|1[1-9]|2[0-9]|3[01]|[Bb]|[Cc]|[Ee]|[Ff]|1[A-Fa-f]);"
)
_RE_CTRL_CRU = re.compile(r"[\x00-\x08\x0B\x0C\x0E-\x1F]")


def _limpa_xml(bruto: bytes) -> str:
    texto = bruto.decode("utf-8", errors="replace")
    texto = _RE_CTRL_ESCAPADO.sub(" ", texto)
    return _RE_CTRL_CRU.sub(" ", texto)


def carrega_inmetro(diretorio: pathlib.Path) -> list[MedidorInmetro]:
    medidores = []
    for arquivo in sorted(diretorio.glob("*.xml")):
        try:
            raiz = ET.fromstring(_limpa_xml(arquivo.read_bytes()))
        except ET.ParseError as erro:
            print(f"  aviso: {arquivo.name} ilegível ({erro})", file=sys.stderr)
            continue
        for no in raiz.findall("DadosAbertosMedidoresVelocidade"):
            medidores.append(MedidorInmetro(no))
    return medidores


# --------------------------------------------------------------------------
# Fusão
# --------------------------------------------------------------------------

def indexa_por_celula(radares: list[Radar], grau: float = 0.01) -> dict:
    grade: dict[tuple[int, int], list[int]] = {}
    for i, r in enumerate(radares):
        grade.setdefault((int(r.lat / grau), int(r.lon / grau)), []).append(i)
    return grade


def vizinhos(grade: dict, radares: list[Radar], lat: float, lon: float,
             raio: float, grau: float = 0.01):
    cy, cx = int(lat / grau), int(lon / grau)
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            for i in grade.get((cy + dy, cx + dx), ()):
                if haversine(lat, lon, radares[i].lat, radares[i].lon) <= raio:
                    yield i


def funde(osm: list[Radar], dnit: list[Radar],
          inmetro: list[MedidorInmetro]) -> tuple[list[Radar], Counter]:
    contagem = Counter()

    # 1. INMETRO -> DNIT, pelo eixo estruturado (UF, BR, km).
    #    É o único casamento confiável: o endereço urbano do INMETRO é texto livre.
    por_rodovia: dict[tuple[str, str], list[MedidorInmetro]] = {}
    for m in inmetro:
        if m.br and m.km is not None:
            por_rodovia.setdefault((m.uf, m.br), []).append(m)

    for r in dnit:
        candidatos = por_rodovia.get((r.uf, r.br), [])
        melhor, menor = None, TOLERANCIA_KM
        for m in candidatos:
            if r.km is None:
                continue
            delta = abs(m.km - r.km)
            if delta <= menor:
                melhor, menor = m, delta
        if melhor:
            r.limite = melhor.limite
            if melhor.sentido != SENTIDO_DESCONHECIDO:
                r.sentido = melhor.sentido
            r.validade = melhor.validade
            r.tipo = melhor.tipo
            r.fontes.add("inmetro")
            contagem["dnit_casado_inmetro"] += 1

    # 2. DNIT -> OSM por proximidade. O DNIT manda na coordenada das federais;
    #    o OSM entra como doador de limite quando o INMETRO não casou.
    resultado = list(osm)
    grade = indexa_por_celula(resultado)

    for r in dnit:
        indices = list(vizinhos(grade, resultado, r.lat, r.lon, RAIO_DEDUPE_M))
        if indices:
            alvo = resultado[min(indices, key=lambda i: haversine(
                r.lat, r.lon, resultado[i].lat, resultado[i].lon))]
            # Coordenada oficial substitui a do OSM.
            alvo.lat, alvo.lon = r.lat, r.lon
            if r.limite != LIMITE_DESCONHECIDO:
                alvo.limite = r.limite
            if r.sentido != SENTIDO_DESCONHECIDO:
                alvo.sentido = r.sentido
                if alvo.eixo != EIXO_DESCONHECIDO and (
                    _diferenca_eixo(alvo.sentido, alvo.eixo) > 30.0
                ):
                    alvo.eixo = EIXO_DESCONHECIDO
            if r.validade:
                alvo.validade = r.validade
            alvo.fontes |= r.fontes
            contagem["dnit_fundido_osm"] += 1
        else:
            resultado.append(r)
            contagem["dnit_novo"] += 1

    for r in resultado:
        r.fonte = "+".join(sorted(r.fontes))

    return resultado, contagem


# --------------------------------------------------------------------------
# Saída
# --------------------------------------------------------------------------

def escreve(radares: list[Radar], saida: pathlib.Path, contagem: Counter,
            inmetro: list[MedidorInmetro]) -> dict:
    saida.mkdir(parents=True, exist_ok=True)
    radares.sort(key=lambda r: (r.lat, r.lon))

    buffer = io.StringIO()
    escritor = csv.writer(buffer, lineterminator="\n")
    escritor.writerow(CABECALHO)
    for r in radares:
        escritor.writerow([
            r.id, f"{r.lat:.6f}", f"{r.lon:.6f}", r.limite, r.sentido,
            r.tipo, r.fonte, r.validade, r.eixo,
        ])
    bruto = buffer.getvalue().encode("utf-8")

    csv_gz = saida / "radares.csv.gz"
    # mtime=0 deixa o gzip reproduzível: mesma entrada, mesmo sha256.
    with gzip.GzipFile(csv_gz, "wb", compresslevel=9, mtime=0) as f:
        f.write(bruto)

    sha = hashlib.sha256(csv_gz.read_bytes()).hexdigest()
    por_fonte = Counter(r.fonte for r in radares)
    com_limite = sum(1 for r in radares if r.limite != LIMITE_DESCONHECIDO)

    manifesto = {
        "versao": date.today().isoformat(),
        "gerado_em": datetime.now().astimezone().isoformat(timespec="seconds"),
        "total": len(radares),
        "com_limite": com_limite,
        "sha256": sha,
        "bytes": csv_gz.stat().st_size,
        "arquivo": "radares.csv.gz",
        "fontes": dict(por_fonte),
    }
    (saida / "manifest.json").write_text(
        json.dumps(manifesto, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )

    pct = 100 * com_limite / len(radares) if radares else 0
    validos = sum(1 for r in radares if r.validade)
    com_sentido = sum(1 for r in radares if r.sentido != SENTIDO_DESCONHECIDO)
    com_eixo = sum(1 for r in radares if r.eixo != EIXO_DESCONHECIDO)
    hoje = date.today().isoformat()
    vencidos = sum(1 for r in radares if r.validade and r.validade < hoje)
    reprovados = sum(1 for m in inmetro if m.resultado == "REPROVADO")

    linhas = [
        "# Relatório de construção do banco",
        "",
        f"Gerado em {manifesto['gerado_em']} — versão `{manifesto['versao']}`.",
        "",
        "## Totais",
        "",
        f"- **{len(radares)}** radares no banco",
        f"- **{com_limite}** com velocidade conhecida ({pct:.1f}%)",
        f"- **{com_sentido}** com sentido conhecido e **{com_eixo}** com eixo da via",
        f"- **{validos}** com data de aferição do INMETRO, dos quais **{vencidos}** vencidas",
        f"- {csv_gz.stat().st_size / 1024:.0f} KB comprimido, sha256 `{sha[:16]}…`",
        "",
        "## Por combinação de fontes",
        "",
        "| fonte | radares |",
        "|---|---|",
    ]
    for fonte, n in por_fonte.most_common():
        linhas.append(f"| `{fonte}` | {n} |")
    linhas += [
        "",
        "## Cruzamento",
        "",
        f"- DNIT casado com INMETRO por BR+km: **{contagem['dnit_casado_inmetro']}**",
        f"- DNIT fundido a um nó do OSM (< {RAIO_DEDUPE_M:.0f} m): {contagem['dnit_fundido_osm']}",
        f"- DNIT sem par no OSM, entrou como novo: {contagem['dnit_novo']}",
        f"- Registros do INMETRO lidos: {len(inmetro)} "
        f"(dos quais {reprovados} reprovados na última aferição)",
        "",
        "> O cruzamento urbano INMETRO × OSM por nome de via ainda não é feito:",
        "> o radar de cidade usa a velocidade do OpenStreetMap.",
        "",
    ]
    (saida / "relatorio.md").write_text("\n".join(linhas), encoding="utf-8")
    return manifesto


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cache", default="cache")
    p.add_argument("--saida", default="dados")
    args = p.parse_args()

    cache = pathlib.Path(args.cache)

    print("lendo OSM…")
    osm = carrega_osm(cache / "osm.json")
    print(f"  {len(osm)} nós")

    print("lendo DNIT…")
    arq_dnit = next(iter(sorted(cache.glob("dnit_pncv.*"))), None)
    arq_dnit = cache / "dnit_pncv.xlsx" if (cache / "dnit_pncv.xlsx").exists() else arq_dnit
    dnit = carrega_dnit(arq_dnit) if arq_dnit else []
    print(f"  {len(dnit)} radares com coordenada válida")

    print("lendo INMETRO…")
    inmetro = carrega_inmetro(cache / "inmetro")
    print(f"  {len(inmetro)} medidores")

    print("fundindo…")
    radares, contagem = funde(osm, dnit, inmetro)

    manifesto = escreve(radares, pathlib.Path(args.saida), contagem, inmetro)
    print(f"\n{manifesto['total']} radares, "
          f"{manifesto['com_limite']} com velocidade "
          f"({100 * manifesto['com_limite'] / manifesto['total']:.1f}%), "
          f"{manifesto['bytes'] / 1024:.0f} KB")


if __name__ == "__main__":
    main()

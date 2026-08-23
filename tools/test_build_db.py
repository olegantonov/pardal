import csv
import gzip
import json
import pathlib
import tempfile
import unittest
from collections import Counter

from build_db import carrega_osm, escreve, funde
from fontes import EIXO_DESCONHECIDO, SENTIDO_DESCONHECIDO, Radar


class SentidoOsmTest(unittest.TestCase):
    def carrega(self, elementos):
        with tempfile.TemporaryDirectory() as diretorio:
            caminho = pathlib.Path(diretorio) / "osm.json"
            caminho.write_text(json.dumps({"elements": elementos}), encoding="utf-8")
            radares = carrega_osm(caminho)
            self.assertEqual(1, len(radares))
            return radares[0]

    @staticmethod
    def via_norte(**tags):
        return [
            {"type": "node", "id": 2, "lat": -15.801, "lon": -47.9},
            {
                "type": "node",
                "id": 1,
                "lat": -15.8,
                "lon": -47.9,
                "tags": {"highway": "speed_camera"},
            },
            {"type": "node", "id": 3, "lat": -15.799, "lon": -47.9},
            {
                "type": "way",
                "id": 10,
                "nodes": [2, 1, 3],
                "tags": {"highway": "primary", **tags},
            },
        ]

    def test_mao_unica_fornece_sentido_e_eixo(self):
        radar = self.carrega(self.via_norte(oneway="yes"))
        self.assertAlmostEqual(0, radar.sentido, delta=1)
        self.assertAlmostEqual(0, radar.eixo, delta=1)

    def test_tag_do_radar_prevalece_sobre_mao_unica(self):
        elementos = self.via_norte(oneway="yes")
        elementos[1]["tags"]["direction"] = "S"
        radar = self.carrega(elementos)
        self.assertEqual(180, radar.sentido)

    def test_sentido_prioritario_descarta_eixo_que_o_contradiz(self):
        elementos = self.via_norte()
        elementos[1]["tags"]["direction"] = "E"
        radar = self.carrega(elementos)
        self.assertEqual(90, radar.sentido)
        self.assertEqual(EIXO_DESCONHECIDO, radar.eixo)

    def test_forward_e_backward_usam_ordem_da_via(self):
        elementos = self.via_norte()
        elementos[1]["tags"]["direction"] = "forward"
        self.assertAlmostEqual(0, self.carrega(elementos).sentido, delta=1)

        elementos[1]["tags"]["direction"] = "backward"
        self.assertAlmostEqual(180, self.carrega(elementos).sentido, delta=1)

    def test_mao_dupla_sem_direcao_fornece_apenas_eixo(self):
        radar = self.carrega(self.via_norte())
        self.assertEqual(SENTIDO_DESCONHECIDO, radar.sentido)
        self.assertAlmostEqual(0, radar.eixo, delta=1)

    def test_caminho_nao_motorizado_nao_fornece_geometria(self):
        radar = self.carrega(self.via_norte(highway="footway", oneway="yes"))
        self.assertEqual(SENTIDO_DESCONHECIDO, radar.sentido)
        self.assertEqual(EIXO_DESCONHECIDO, radar.eixo)

    def test_relacao_enforcement_prevalece_sobre_via(self):
        elementos = self.via_norte(oneway="-1")
        elementos.append(
            {
                "type": "relation",
                "id": 20,
                "tags": {"type": "enforcement", "enforcement": "maxspeed"},
                "members": [
                    {"type": "node", "ref": 2, "role": "from"},
                    {"type": "node", "ref": 3, "role": "to"},
                    {"type": "node", "ref": 1, "role": "device"},
                ],
            }
        )
        radar = self.carrega(elementos)
        self.assertAlmostEqual(0, radar.sentido, delta=1)

    def test_relacao_sem_to_usa_dispositivo_na_via_como_destino(self):
        elementos = self.via_norte()
        elementos.append(
            {
                "type": "relation",
                "id": 20,
                "tags": {"type": "enforcement", "enforcement": "maxspeed"},
                "members": [
                    {"type": "node", "ref": 2, "role": "from"},
                    {"type": "node", "ref": 1, "role": "device"},
                ],
            }
        )
        self.assertAlmostEqual(0, self.carrega(elementos).sentido, delta=1)

    def test_relacoes_opostas_guardam_eixo_sem_inventar_sentido(self):
        elementos = self.via_norte()
        for relacao_id, origem in ((20, 2), (21, 3)):
            elementos.append(
                {
                    "type": "relation",
                    "id": relacao_id,
                    "tags": {"type": "enforcement", "enforcement": "maxspeed"},
                    "members": [
                        {"type": "node", "ref": origem, "role": "from"},
                        {"type": "node", "ref": 1, "role": "device"},
                    ],
                }
            )
        radar = self.carrega(elementos)
        self.assertEqual(SENTIDO_DESCONHECIDO, radar.sentido)
        self.assertAlmostEqual(0, radar.eixo, delta=1)

    def test_cruzamento_ambiguo_nao_inventa_eixo(self):
        elementos = self.via_norte()
        elementos += [
            {"type": "node", "id": 4, "lat": -15.8, "lon": -47.901},
            {"type": "node", "id": 5, "lat": -15.8, "lon": -47.899},
            {
                "type": "way",
                "id": 11,
                "nodes": [4, 1, 5],
                "tags": {"highway": "secondary"},
            },
        ]
        radar = self.carrega(elementos)
        self.assertEqual(EIXO_DESCONHECIDO, radar.eixo)
        self.assertEqual(SENTIDO_DESCONHECIDO, radar.sentido)


class SaidaTest(unittest.TestCase):
    def test_eixo_vai_na_ultima_coluna_do_csv(self):
        radar = Radar(id="osm-1", lat=-15.8, lon=-47.9, eixo=37, fontes={"osm"})
        radar.fonte = "osm"
        with tempfile.TemporaryDirectory() as diretorio:
            saida = pathlib.Path(diretorio)
            escreve([radar], saida, Counter(), [])
            with gzip.open(saida / "radares.csv.gz", "rt", newline="") as arquivo:
                linhas = list(csv.DictReader(arquivo))

        self.assertEqual("37", linhas[0]["eixo"])


class FusaoTest(unittest.TestCase):
    def test_sentido_oficial_descarta_eixo_osm_que_o_contradiz(self):
        osm = Radar(
            id="osm-1",
            lat=-15.8,
            lon=-47.9,
            eixo=0,
            fonte="osm",
            fontes={"osm"},
        )
        dnit = Radar(
            id="dnit-1",
            lat=-15.8,
            lon=-47.9,
            sentido=90,
            fonte="dnit",
            fontes={"dnit", "inmetro"},
        )

        resultado, _ = funde([osm], [dnit], [])

        self.assertEqual(90, resultado[0].sentido)
        self.assertEqual(EIXO_DESCONHECIDO, resultado[0].eixo)


if __name__ == "__main__":
    unittest.main()

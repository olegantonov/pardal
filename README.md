# Pardal

**Resumo.** App Android que toca bipes quando o carro se aproxima de um radar de
velocidade. Serve a quem dirige uma **BYD Dolphin Mini (DiLink 3.0, Android 10)**:
a central multimídia não tem Google Play Services nem motor de voz, e os apps de
navegação comuns não avisam radar nela. O Pardal sobe sozinho quando o carro liga
e roda em segundo plano, por baixo do Waze ou do Organic Maps. Não desenha mapa e
não pede conta.

**Estado atual:** versão 0.1.9 (`versionName` em `app/build.gradle.kts`,
`versionCode` 10), com APK publicado em
[GitHub Releases](https://github.com/olegantonov/pardal/releases). A última base
de radares publicada (release `dados`, versão 2026-08-23) tem 10.415 radares.

![Fluxo do Pardal: a base de radares sai de OpenStreetMap, DNIT e INMETRO, vira um release no GitHub, e o app cruza essa base com o GPS para tocar os bipes](docs/como-funciona.svg)

## Para quem é

- Quem dirige uma BYD Dolphin Mini com DiLink 3.0. O app foi testado nessa
  central, e as notas de [docs/central-byd.md](docs/central-byd.md) valem para ela.
- Quem tem outra central ou aparelho com Android 10 ou mais novo e GPS. O APK
  roda, mas os passos da seção "Na BYD especificamente" não se aplicam.

## Como avisa

Só com bipes, porque a central não tem motor de TTS instalado. O vocabulário é
ritmo e altura:

| Situação | Som |
|---|---|
| ~20 s do radar (no mínimo 300 m) | 1 bipe |
| ~10 s do radar (no mínimo 150 m) | 2 bipes |
| ~4 s do radar (no mínimo 60 m) | 3 bipes rápidos |
| Mais de 7 km/h acima do limite | os mesmos padrões, em tom grave |

Os limiares contam **tempo**, com um piso em metros para baixa velocidade. A
100 km/h, 500 m são 18 segundos; a 40 km/h, são 45 segundos. Um limiar fixo em
metros chega tarde na estrada ou vira ruído na cidade.

O app só alerta com o carro acima de 15 km/h e com o radar dentro de um corredor
à frente. A meia largura do corredor começa em 25 m junto ao carro e cresce 6 cm
por metro: a 300 m ela tem 43 m, e uma marginal 50 m ao lado fica fora. O eixo
da via no OSM e o sentido, quando a base o conhece, descartam rua transversal e
pista contrária.

## A tela do app

A tela liga e desliga o serviço e mostra o status: serviço, permissão, banco
carregado, posição e velocidade. Ela também corrige a base:

- **RADAR AQUI** grava a posição atual como ponto próprio. Em seguida você toca
  o limite, se souber: 40, 50, 60, 70, 80, 100 ou 120 km/h.
- **IGNORAR ESTE** silencia o último radar que alertou.
- **Meus pontos** lista as duas edições e desfaz qualquer uma.

O app guarda essas edições em `meus_radares.csv` e `descartados.csv`, fora da
base. A atualização da base não apaga nenhuma delas.

Os ajustes "Iniciar junto com o carro" e "Ignorar radar com aferição vencida"
também ficam nessa tela. O segundo vem desligado (veja [DADOS.md](DADOS.md)).

## De onde vêm os radares

A base junta três fontes públicas. O cruzamento, as contagens e as limitações
estão em [DADOS.md](DADOS.md).

| Fonte | O que entrega | Licença |
|---|---|---|
| [OpenStreetMap](https://www.openstreetmap.org) | coordenada, limite e eixo da via; 9.201 nós, a única fonte com radar urbano | [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) |
| [DNIT / PNCV](https://servicos.dnit.gov.br/dadosabertos/dataset/controle-de-velocidade) | coordenada oficial de 1.774 radares de rodovia federal, sem a velocidade | dado público do Governo Federal (Lei de Acesso à Informação) |
| [INMETRO / PSIE](https://psie.inmetro.gov.br) | velocidade fiscalizada, sentido e **validade da aferição** de 35.330 medidores em 26 UFs, sem coordenada | dado público do Inmetro |

Todo medidor de velocidade do país passa por verificação metrológica, e o PSIE
publica o resultado. **Radar com aferição vencida ou reprovada não pode multar.**
O Pardal carrega essa data e pode filtrar por ela. O pipeline casa o INMETRO com
o DNIT pela rodovia e pelo quilômetro: 1.391 dos 1.774 radares federais ganham
velocidade, sentido e validade oficiais. O radar urbano continua com o `maxspeed`
do OpenStreetMap.

O banco gerado é obra derivada do OpenStreetMap e herda a ODbL: você pode usar e
redistribuir, com atribuição ao OpenStreetMap e mantendo a mesma licença.

## Requisitos

No carro ou aparelho:

- Android 10 (API 29) ou mais novo, com GPS. Google Play Services não é
  necessário: o app lê o GPS direto do `LocationManager`.
- `adb` num computador, para instalar e conceder as permissões.

Para compilar:

- JDK 17 ou mais novo (o CI usa o 21).
- Android SDK com a plataforma 34. O wrapper (`./gradlew`) baixa o Gradle 8.9; o
  projeto usa Android Gradle Plugin 8.5.2 e Kotlin 1.9.24.

Para gerar a base de radares:

- Python 3 (o CI usa o 3.12) com `pandas` e `openpyxl`, que leem a planilha do
  DNIT.

## Instalação

Pelo APK publicado: baixe o `pardal-v0.1.9.apk` em
[Releases](https://github.com/olegantonov/pardal/releases) e instale por ADB.

```bash
adb connect <ip-da-central>:5555
adb install -r pardal-v0.1.9.apk
```

Ou compile a partir do código:

```bash
git clone https://github.com/olegantonov/pardal
cd pardal
./gradlew assembleDebug
adb connect <ip-da-central>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

O APK de debug e o de release têm assinaturas diferentes. Para trocar um pelo
outro, desinstale o anterior.

Depois, na central:

```bash
# a permissão de localização não é pedível por ADB em toda ROM
adb shell pm grant org.danielmarques.pardal android.permission.ACCESS_FINE_LOCATION

# a localização vem desligada de fábrica em muitas centrais
adb shell settings put secure location_mode 3
```

Abra o app uma vez. Ele liga o serviço e, a partir daí, sobe sozinho a cada
partida do carro.

### Na BYD especificamente

A central tem dois bloqueios. Os dois estão detalhados em
[docs/central-byd.md](docs/central-byd.md).

**A central desliga a localização a cada boot.** Conceda esta permissão e o app
religa a localização sozinho:

```bash
adb shell pm grant org.danielmarques.pardal android.permission.WRITE_SECURE_SETTINGS
```

**O autostart vem bloqueado de fábrica.** O ROM filtra `BOOT_COMPLETED` de app de
terceiro (`ssc_skip` no logcat). Isso é uma preferência com tela própria, não uma
trava. Abra:

```bash
adb shell am start -n com.byd.appstartmanagement/.frame.AppStartManagement
```

Na lista **"Desativar Inicialização Automática"**, deixe o Pardal em **`DESL`**.
O rótulo é literal: `LIG` quer dizer autostart desativado. Feito isso, o app sobe
sozinho com o carro.

O app também declara um serviço de acessibilidade (`KeepAliveService`) como
caminho reserva de autostart. Ele não declara tipo de evento nem lê a tela; só
sobe o alerta quando o sistema o vincula.

O instalador de fábrica da DiLink aborta qualquer instalação pela interface. A
atualização automática do APK só funciona com o `com.android.packageinstaller`
substituído (o `Unlock_Alx.apk`). A instalação por `adb install` funciona de
qualquer jeito.

## Atualizações

Dois canais independentes, os dois em GitHub Releases:

- **Banco de radares.** O workflow `dados.yml` reescreve a tag `dados` a cada
  rodada, o que dá uma URL estável. O app lê o `manifest.json`, compara a
  versão, baixa, confere o sha256 e troca o arquivo por rename atômico. Um
  download interrompido não substitui o banco bom.
- **APK.** O app procura na API de releases a maior versão `v*` que tenha APK e
  instala pelo `PackageInstaller`. Ele só oferece a instalação com o carro parado.

Cada fonte tem uma cópia de reserva numa release própria: `fonte-osm`,
`fonte-dnit` e `fonte-inmetro`. Quando o Overpass, o portal do DNIT ou o PSIE
não respondem, a rodada usa a cópia e avisa no relatório. Se faltar o arquivo de
alguma UF do INMETRO, a rodada para e o app continua com o banco anterior. O
PSIE não aceita conexões do GitHub Actions, então a cópia do INMETRO se renova à
mão, de uma máquina que o site aceite (instruções em `tools/guardar_inmetro.sh`).

O app verifica no boot e uma vez por dia, pelo 4G da central. Não precisa de
Wi-Fi.

## Importar outra base

As duas melhores bases brasileiras não podem entrar neste repositório: o
[MapaRadar](https://maparadar.com) é CC BY-NC-ND 4.0 e o
[SCDB](https://www.scdb.info) é pago. As duas permitem **uso pessoal**, então o
app lê o formato e você traz o arquivo:

```bash
adb push maparadar.csv /sdcard/Android/data/org.danielmarques.pardal/files/importar.csv
```

Reabra o app. O importado tem precedência; o que ele não cobre continua vindo da
base pública. Com o export completo do MapaRadar, o banco fica com cerca de 23,7
mil radares.

O formato aceito é o CSV de POI usado por esses exportadores e pela maioria dos
aparelhos de GPS: `longitude,latitude,Descrição - 60 kmh@60`. O app detecta a
ordem das colunas.

## Modo replay

Testar alerta de radar exige dirigir até um radar. O Pardal aceita um percurso
gravado no lugar do GPS:

```bash
# arquivo: lat,lon,rumo,velocidade_kmh  (rumo vazio = calculado do ponto anterior)
adb push percurso.csv /sdcard/Android/data/org.danielmarques.pardal/files/
adb shell am start -n org.danielmarques.pardal/.ui.MainActivity --es trace percurso.csv
adb logcat -s PardalService:I PardalAudio:I
```

## Desenvolvimento

```bash
./gradlew test                                          # 46 testes de unidade (JUnit), sem emulador
python3 -m unittest discover -s tools -p 'test_*.py'    # 12 testes do pipeline de dados
python3 tools/fetch_osm.py      --cache cache
python3 tools/fetch_dnit.py     --cache cache
python3 tools/fetch_inmetro.py  --cache cache           # ~54 min: respeita o Crawl-delay do PSIE
python3 tools/build_db.py       --cache cache --saida dados
python3 tools/gen_beeps.py                              # regera os WAVs
```

O merge escreve um `dados/relatorio.md` com as contagens por fonte, para auditar
cada rodada. O CI (`ci.yml`) roda os dois conjuntos de testes e o
`assembleDebug` a cada push na `main`.

## Aviso

O Pardal é um auxílio de direção. A base pode estar incompleta ou desatualizada,
um radar novo pode não estar mapeado, e a velocidade indicada pode divergir da
sinalização da via. **Quem responde pelo limite é o motorista.** Use o app como
lembrete, não como autorização.

## Licença

Código sob [MIT](LICENSE). Os dados têm licenças próprias; veja [DADOS.md](DADOS.md).

Este produto inclui dados do OpenStreetMap, © colaboradores do OpenStreetMap,
disponíveis sob a [Open Database License](https://www.openstreetmap.org/copyright).

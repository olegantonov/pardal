# Pardal

Alerta sonoro de radares para centrais multimídia Android, feito para a
**BYD Dolphin Mini (DiLink 3.0, Android 10)** — onde não há Google Play
Services, não há motor de voz, e os apps de navegação comuns não avisam nada.

O Pardal sobe sozinho quando o carro liga, fica em segundo plano por baixo do
Waze ou do Organic Maps, e **bipa ao se aproximar de um radar**. Sem tela, sem
mapa, sem conta.

## Como avisa

Só bipes — a central não tem nenhum motor de TTS instalado, então voz está fora.
O vocabulário é ritmo e altura:

| Situação | Som |
|---|---|
| ~20 s do radar | 1 bipe |
| ~10 s do radar | 2 bipes |
| ~4 s do radar | 3 bipes rápidos |
| Acima do limite | os mesmos padrões, em tom grave |

Os limiares são **em tempo, não em distância**. A 100 km/h, 500 m são 18
segundos; a 40 km/h, são 45 segundos. Um limiar fixo em metros ou chega tarde
na estrada ou vira ruído na cidade.

Só alerta com o carro acima de 15 km/h e com o radar dentro de um corredor à
frente. A meia largura é de 25 m junto ao carro e cresce 6 cm por metro — a
300 m, uma marginal 50 m ao lado já fica fora. O eixo da via no OSM e o sentido
disponível também filtram rua transversal e pista contrária.

## A base de dados

10.415 radares, montados a partir de três fontes oficiais e complementares:

| Fonte | O que entrega | Cobertura |
|---|---|---|
| [OpenStreetMap](https://www.openstreetmap.org) | coordenada, limite e geometria da via | 9.201 radares, o único com geometria urbana |
| [DNIT / PNCV](https://servicos.dnit.gov.br/dadosabertos/dataset/controle-de-velocidade) | coordenada oficial | 1.774 radares de rodovia federal |
| [INMETRO / PSIE](https://psie.inmetro.gov.br) | velocidade fiscalizada, sentido, **validade da aferição** | 35.330 medidores em 26 UFs |

O INMETRO é a peça que nenhum app de radar usa: todo medidor de velocidade do
país passa por verificação metrológica anual, e o PSIE publica o resultado.
**Radar com aferição vencida ou reprovada não pode multar.** O Pardal carrega
essa data e pode filtrar por ela.

Detalhes do cruzamento, das licenças e das limitações conhecidas: [DADOS.md](DADOS.md).

## Instalação

Ainda não há release publicado. Para instalar a partir do código:

```bash
git clone https://github.com/olegantonov/pardal
cd pardal
./gradlew assembleDebug
adb connect <ip-da-central>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Depois, na central:

```bash
# a permissão de localização não é pedível por ADB em toda ROM
adb shell pm grant org.danielmarques.pardal android.permission.ACCESS_FINE_LOCATION

# a localização vem desligada de fábrica em muitas centrais
adb shell settings put secure location_mode 3
```

Abra o app uma vez. Ele liga o serviço, e a partir daí sobe sozinho a cada
partida do carro.

### Na BYD especificamente

Duas coisas da central mordem, e as duas estão detalhadas em
[docs/central-byd.md](docs/central-byd.md):

**A localização é desligada a cada boot.** Conceda esta permissão e o app
religa sozinho:

```bash
adb shell pm grant org.danielmarques.pardal android.permission.WRITE_SECURE_SETTINGS
```

**O autostart vem bloqueado de fábrica.** O ROM filtra `BOOT_COMPLETED` de app
de terceiro (`ssc_skip` no logcat), mas isso é uma preferência com tela própria,
não uma trava. Abra:

```bash
adb shell am start -n com.byd.appstartmanagement/.frame.AppStartManagement
```

Na lista **"Desativar Inicialização Automática"**, deixe o Pardal em **`DESL`**
— o rótulo é literal, `LIG` quer dizer autostart desativado. Feito isso o app
sobe sozinho com o carro.

O instalador de fábrica da DiLink também aborta qualquer instalação pela
interface; é preciso ter substituído o `com.android.packageinstaller` (o
`Unlock_Alx.apk`) para a atualização automática do APK funcionar. Instalar por
`adb install` funciona de qualquer jeito.

## Atualizações

Dois canais independentes, os dois em GitHub Releases:

- **Banco de radares** — a tag `dados` é reescrita a cada rodada do pipeline, o
  que dá uma URL estável. O app lê o `manifest.json`, compara a versão, baixa,
  confere o sha256 e troca o arquivo por rename atômico. Um download
  interrompido nunca substitui o banco bom.
- **APK** — via API de releases; instala pela `PackageInstaller`, e só oferece
  com o carro parado.

Verifica no boot e uma vez por dia. Funciona pelo 4G da central, sem Wi-Fi.

## Importar outra base

As duas melhores bases brasileiras não podem ser redistribuídas aqui — o
[MapaRadar](https://maparadar.com) é CC BY-NC-ND e o [SCDB](https://www.scdb.info)
é pago. As duas permitem **uso pessoal**, então o app sabe ler o formato e você
traz o arquivo:

```bash
adb push maparadar.csv /sdcard/Android/data/org.danielmarques.pardal/files/importar.csv
```

Reabra o app. O importado tem precedência; o que ele não cobre continua vindo da
base pública. Com o export completo do MapaRadar o banco fica com cerca de 23,7
mil radares.

O formato aceito é o CSV de POI usado por esses exportadores e pela maioria dos
aparelhos de GPS — `longitude,latitude,Descrição - 60 kmh@60`. A ordem das
colunas é detectada sozinha.

## Modo replay

Testar alerta de radar normalmente exige dirigir até um radar. O Pardal aceita
um percurso gravado no lugar do GPS:

```bash
# arquivo: lat,lon,rumo,velocidade_kmh  (rumo vazio = calculado do ponto anterior)
adb push percurso.csv /sdcard/Android/data/org.danielmarques.pardal/files/
adb shell am start -n org.danielmarques.pardal/.ui.MainActivity --es trace percurso.csv
adb logcat -s PardalService:I PardalAudio:I
```

## Desenvolvimento

```bash
./gradlew test              # 22 testes de unidade, sem emulador
python3 tools/fetch_osm.py      --cache cache
python3 tools/fetch_dnit.py     --cache cache
python3 tools/fetch_inmetro.py  --cache cache      # ~54 min: respeita o Crawl-delay do PSIE
python3 tools/build_db.py       --cache cache --saida dados
python3 tools/gen_beeps.py      # regera os WAVs
```

O merge escreve um `dados/relatorio.md` com as contagens por fonte, para dar
para auditar cada rodada.

## Aviso

O Pardal é um auxílio de direção. A base pode estar incompleta ou
desatualizada, um radar novo pode não estar mapeado, e a velocidade indicada
pode divergir da sinalização real da via. **Quem responde pelo limite é o
motorista.** Use como lembrete, não como autorização.

## Licença

Código sob [MIT](LICENSE). Os dados têm licenças próprias — veja [DADOS.md](DADOS.md).

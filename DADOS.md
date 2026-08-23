# Fontes de dados, licenças e limitações

## O que entra no banco

### OpenStreetMap — geometria

Consulta Overpass por `node[highway=speed_camera]` e `node[enforcement=maxspeed]`
no Brasil. **9.201 nós**, dos quais 8.219 (89%) têm `maxspeed`.

É a única fonte com coordenada de radar urbano, e por isso é a espinha
geométrica do banco.

**Licença: [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/).** O banco
gerado é uma obra derivada e herda a ODbL: pode ser usado e redistribuído, com
atribuição ao OpenStreetMap e mantendo a mesma licença.

### DNIT / PNCV — coordenada oficial das federais

Planilha do Plano Nacional de Controle de Velocidade, obtida pela API CKAN do
DNIT para pegar sempre o recurso mais recente. **1.774 radares** com
`Coordenadas (Lat/Long)`, `Rodovia`, `Km` e `Município`.

**Não traz a velocidade fiscalizada** e cobre apenas rodovia federal.

Dado público do Governo Federal, sob a Lei de Acesso à Informação.

### INMETRO / PSIE — velocidade, sentido e aferição

`https://psie.inmetro.gov.br/dados-abertos/{UF}/medidores.xml`, um arquivo por
estado. **35.330 medidores** em 26 UFs.

Cada registro traz `VelocidadeNominal`, `Sentido`, `TipoMedidor`,
`UltimoResultado` e `DataValidade` da verificação metrológica — mas a
localização é texto livre (`LocalVerificacao`), sem coordenada.

Dado público do Inmetro.

## Duas armadilhas que custaram tempo

**`DF/medidores.xml` responde 404.** Não é buraco de cobertura: a metrologia do
Distrito Federal é feita pelo IPEM-GO, então os radares do DF estão dentro do
arquivo de Goiás (`VIA MN2 QNM 07 - CEILANDIA`, `DF-075 (EPNB) KM 02`).

**O XML de SP contém `&#x2;`**, um caractere de controle inválido em XML 1.0.
Dois registros nisso derrubavam o parser e custavam os 9.413 medidores do estado
inteiro. O pipeline sanitiza antes de ler.

## Como as fontes são cruzadas

```
INMETRO --(UF + número da BR + km, tolerância 150 m)--> DNIT
DNIT ----(proximidade < 60 m)-------------------------> OSM
```

O casamento INMETRO × DNIT só é feito no eixo rodovia + quilômetro, que é a
única parte estruturada do endereço do INMETRO. **1.391 dos 1.774 radares do
DNIT (78%) casam**, e ganham velocidade, sentido e validade oficiais.

Onde o DNIT tem coordenada e o OSM também, a do DNIT prevalece.

### Limitação conhecida: radar urbano não tem velocidade oficial

O endereço urbano do INMETRO é texto livre e irregular
(`VIA MN2 QNM 07 CONJ. A LT. 46 - CEILANDIA`, `GO-210, KM 410+234M`), sem
coordenada. O pipeline já conhece a via de cada nó para determinar seu eixo,
mas cruzar esses endereços com nomes e números do OSM ainda exigiria casamento
por similaridade textual — com taxa de erro que não dá para aceitar sem
validação.

**Enquanto isso não é feito, o radar de cidade usa o `maxspeed` do
OpenStreetMap.** Cerca de 30 mil registros do INMETRO ficam sem uso.

### Limitação conhecida: sentido ainda é parcial

O pipeline combina, nesta ordem, a tag `direction` do radar, relações
`type=enforcement`, a mão única da via e `forward`/`backward` relativos ao eixo
do OSM. Com isso, **7.022 dos 10.415 radares (67,4%)** têm sentido conhecido e
**8.520 (81,8%)** têm ao menos o eixo da via.

O eixo sem sentido serve para rejeitar uma rua transversal, mas não distingue
as duas mãos. Nos demais casos, o app usa o corredor projetado à frente do
carro; em pista dupla estreita sem sentido conhecido ainda pode haver alerta da
mão contrária.

### Sobre a aferição vencida

612 dos 1.260 radares com data conhecida aparecem com aferição vencida. **Isso
não significa que metade dos radares está irregular** — o arquivo do PSIE é um
instantâneo atualizado periodicamente, e um radar reaferido depois da publicação
continua aparecendo com a data antiga.

Por isso o filtro `Ignorar radar com aferição vencida` vem **desligado**: deixar
de avisar por causa de dado atrasado é pior que avisar demais.

## Bases que ficaram de fora, e por quê

**[MapaRadar](https://maparadar.com)** — licença CC BY-NC-ND 4.0. O `ND` proíbe
redistribuir obra derivada e o `NC` proíbe uso comercial; nenhum dos dois é
compatível com a ODbL do OpenStreetMap. Não pode entrar no repositório.

**[SCDB](https://www.scdb.info)** — base proprietária, 9,95 EUR por 12 meses.
Não pode ser redistribuída.

Nos dois casos o uso pessoal é permitido pelos próprios termos. Por isso o
caminho é o **importador local**: você baixa o arquivo com a sua conta e importa
no app, e o dado nunca passa pelo repositório.

## Atribuição

Este produto inclui dados do OpenStreetMap, © colaboradores do OpenStreetMap,
disponíveis sob a [Open Database License](https://www.openstreetmap.org/copyright).

# Changelog

Mudanças do Pardal, no formato [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/).
As versões seguem as tags `v*` do repositório.

> Reconstruído em 2026-12-28 a partir do `git log`, das tags e das anotações de
> desenvolvimento. Não existem as tags `v0.1.3`, `v0.1.5` nem `v0.1.6`: o que
> entrou entre uma tag e a seguinte está na versão seguinte.

## [Não lançado]

Mudanças que já estão na `main`. O último APK publicado continua sendo o 0.1.9.

### Adicionado

- Cópia de reserva de cada fonte de dados, em releases próprias (`fonte-osm`,
  `fonte-dnit` e `fonte-inmetro`). O relatório da rodada avisa quando uma fonte
  veio da cópia.
- `tools/guardar_inmetro.sh`, que renova a cópia do INMETRO com as UFs que vieram
  do site. Serve ao workflow e à renovação manual, porque o PSIE não aceita
  conexões do GitHub Actions.
- Diagrama do fluxo em `docs/como-funciona.svg`.

### Alterado

- README revisado, com requisitos, estado atual, instalação pelo APK de Releases
  e as fontes de dados com suas licenças.

### Corrigido

- O app respondia que estava atualizado mesmo com versão nova publicada, porque
  a release da base (`dados`) tomava a marca "latest" do GitHub. A rodada mensal
  não toma mais a marca, e o app passa a procurar a maior versão `v*` que tenha
  APK, sem depender dela.
- A rodada mensal da base parava quando o portal do DNIT ou o Overpass não
  respondia. Agora usa a cópia guardada e segue.
- Sem resposta do PSIE, a rodada de 2026-12-19 levou quase duas horas e publicou
  a base sem nenhuma data de aferição. Agora `fetch_inmetro.py` desiste do site
  depois de duas requisições seguidas sem resposta e usa a cópia. Se faltar
  alguma UF, a rodada para e o app continua com a base anterior.

## [0.1.9] - 2026-08-23

### Alterado

- O cone de 40° do filtro geométrico virou corredor lateral à frente do carro: a
  meia largura é de 25 m junto ao carro e cresce 6 cm por metro de avanço.
  `Geo.projeta` devolve o avanço e o desvio em metros. A 300 m o cone tolerava
  cerca de 193 m de desvio, e o corredor tolera cerca de 43 m.
- O rumo só entra no filtro quando é confiável: tem bearing, velocidade acima de
  15 km/h e precisão de até 15°. Rumo duvidoso desliga o filtro geométrico, para
  não calar o alerta por dúvida.
- `fetch_osm.py` passa a trazer as vias que contêm o radar e as relações
  `type=enforcement`. Com isso, `build_db.py` deriva o sentido e grava o eixo da
  via numa coluna nova no fim do CSV, que APKs antigos ignoram. A base tem 10.415
  radares, 7.022 deles (67,4%) com sentido e 8.520 (81,8%) com eixo. Antes eram
  596 de 10.385 (5,7%) com sentido.
- A CI passa a rodar os testes do pipeline de dados (`tools/test_*.py`).

## [0.1.8] - 2026-08-23

### Adicionado

- Marcar e ignorar radares com um toque: `RADAR AQUI` grava um ponto na posição
  do GPS e `IGNORAR ESTE` descarta o radar do último alerta. Quando o carro passa
  a menos de 400 m de um ponto próprio ainda sem limite, a fileira de limites
  reaparece. A tela Meus pontos serve para desfazer. As edições ficam em
  `meus_radares.csv` e `descartados.csv`, fora da base que o auto-update
  substitui.

### Alterado

- `docs/central-byd.md` corrigido. O `ssc_skip` não é trava do ROM, e sim a
  preferência "Desativar Inicialização Automática" da central (`LIG` quer dizer
  autostart desativado). Basta deixar o Pardal em `DESL` para ele subir com o
  carro.

### Corrigido

- O job de inicialização se reagendava a cada 10 s durante a viagem inteira.
  Agora só se reagenda enquanto o serviço não sobe, e com intervalo de 60 s.

## [0.1.7] - 2026-08-21

### Adicionado

- O serviço religa a localização ao iniciar quando tem `WRITE_SECURE_SETTINGS`,
  concedida por ADB, porque a central zera `location_mode` a cada boot. Sem a
  permissão, avisa e segue.
- `JobService` persistido e `AccessibilityService` mínimo, como tentativas de
  autostart. Nenhum dos dois passa pelo filtro do boot. Continuam no código
  porque funcionam com o aparelho já em uso.
- `docs/central-byd.md`, com os caminhos de autostart testados.

## [0.1.4] - 2026-08-21

### Corrigido

- A instalação de APK não abria a tela de confirmação. Faltava o receptor que
  dispara o Intent de `STATUS_PENDING_USER_ACTION` devolvido pela
  `PackageInstaller`.

## [0.1.2] - 2026-08-21

### Adicionado

- Um segundo toque em Atualizar baixa o APK novo, confere se o arquivo não veio
  truncado e abre o instalador do sistema. Com o carro em movimento, o pedido é
  recusado.

## [0.1.1] - 2026-08-21

### Corrigido

- Os botões da tela principal mudavam de lugar conforme o texto de status. Os
  controles foram para o topo.
- O resultado da verificação de atualização piscava e sumia. Agora fica guardado
  no bloco de status.

## [0.1.0] - 2026-08-21

### Adicionado

- Primeira versão. É um serviço em primeiro plano que lê o GPS pelo
  `LocationManager`, sem Play Services, e toca bipes ao se aproximar de um radar.
  Os limiares são em tempo, e o tom fica grave acima do limite.
- Banco público cruzado de OpenStreetMap, DNIT e INMETRO, com o pipeline em
  `tools/`, e importação local de outra base (`importar.csv`).
- Atualização automática do banco pela tag `dados` e verificação de APK novo em
  GitHub Releases.
- Modo replay de percurso gravado (`TraceReplay`).
- Workflows de CI, publicação do APK por tag `v*` e atualização mensal do banco.
- 30 testes de unidade em JVM.

### Corrigido

- O workflow do APK falhava em 0 s porque o contexto `secrets` não existe em
  `if:`. Agora passa por `env`.
- O `lintRelease` bloqueava o release pela regra `ExpiredTargetSdkVersion`. O
  `targetSdk` 29 é deliberado.

[Não lançado]: https://github.com/olegantonov/pardal/compare/v0.1.9...HEAD
[0.1.9]: https://github.com/olegantonov/pardal/compare/v0.1.8...v0.1.9
[0.1.8]: https://github.com/olegantonov/pardal/compare/v0.1.7...v0.1.8
[0.1.7]: https://github.com/olegantonov/pardal/compare/v0.1.4...v0.1.7
[0.1.4]: https://github.com/olegantonov/pardal/compare/v0.1.2...v0.1.4
[0.1.2]: https://github.com/olegantonov/pardal/compare/v0.1.1...v0.1.2
[0.1.1]: https://github.com/olegantonov/pardal/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/olegantonov/pardal/releases/tag/v0.1.0

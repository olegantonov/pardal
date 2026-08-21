# O que a central da BYD bloqueia

Notas de engenharia reversa feitas na DiLink 3.0 do Dolphin Mini (Android 10,
build `BYD-AUTO/DiLink3.0/DiLink3.0:10/QKQ1.210910.001`). Valem para qualquer
app de terceiro nessa central, não só para o Pardal.

## `ssc_skip`: o ROM descarta o autostart de app de terceiro

O framework da BYD tem um filtro que aparece no logcat como `ssc_skip`. Ele
intercepta três caminhos:

```
BroadcastQueue: ssc_skip reciever for uid 10079 name = org.danielmarques.pardal,
                broadcast=android.intent.action.BOOT_COMPLETED
BroadcastQueue: ssc_skip reciever for uid 10079 name = org.danielmarques.pardal ignored !!!
ssc_skip: bindServiceLocked 1000 want to bind 10079 package org.danielmarques.pardal ignored !!!
ActivityManager: ssc_skip startServiceLocked ...
```

O sufixo `ignored !!!` é o descarte de fato. Num boot limpo ele atingiu
`com.google.android.googlequicksearchbox`, `com.iternio.abrpapp`,
`com.aurora.store` e este app.

### O que foi testado e **não** resolve

| Tentativa | Resultado |
|---|---|
| `BOOT_COMPLETED` no manifesto | descartado com `ignored !!!` |
| `MY_PACKAGE_REPLACED` (após atualização) | idem — o app fica parado até o próximo boot |
| `JobScheduler` com `setPersisted(true)` | o job é aceito e aparece como `PERSISTED`, mas **não é restaurado** depois do reboot; some do `dumpsys jobscheduler` |
| `AccessibilityService` (o truque do OverDrive) | o serviço é vinculado quando ligado com o aparelho já em uso, mas no boot o `bindServiceLocked` é bloqueado pelo `ssc_skip` |
| `settings global ssc_whitelist` | não é o mecanismo do ROM; é configuração do próprio OverDrive |
| `settings secure ssc_whitelist` | idem |
| `dumpsys deviceidle whitelist +pacote` | é aceito e persiste, mas não afeta o `ssc_skip` |

### O que ainda não sabemos

`com.overdrive.app` **passa** pelo filtro: nunca recebe `ignored !!!`, e seu
serviço de acessibilidade é vinculado no boot. Os dois apps estão em
`/data/app`, sem diferença de flags de instalação, e a string `overdrive` não
aparece em `/system/framework/services.jar`. O critério que o ROM usa para
distinguir os dois continua desconhecido.

## `location_mode` volta a zero a cada boot

Verificado em quatro reinicializações seguidas: a central grava
`Settings.Secure.LOCATION_MODE = 0` na inicialização. Um app de navegação que
dependa de GPS sobe cego toda vez.

**Contorno usado pelo Pardal:** declarar `WRITE_SECURE_SETTINGS` no manifesto e
o usuário concede uma vez por ADB —

```bash
adb shell pm grant org.danielmarques.pardal android.permission.WRITE_SECURE_SETTINGS
```

A permissão é `signature|privileged|development`, e a flag `development` é o que
a torna concedível por ADB. Com ela o serviço religa a localização sozinho ao
iniciar. Sem ela o app funciona igual, mas você precisa ligar a localização à
mão depois de cada partida.

## Bind da acessibilidade não pega só ligando na tela

Marcar o serviço nas configurações deixa ele em `Enabled services` mas fora de
`Bound services`. O que faz vincular é desligar o interruptor geral antes de
reescrever a lista:

```bash
adb shell settings put secure accessibility_enabled 0
adb shell settings put secure enabled_accessibility_services '<lista completa>'
adb shell settings put secure accessibility_enabled 1
```

## O instalador de fábrica aborta instalações

Sem substituir o `com.android.packageinstaller`, o fluxo
`android.content.pm.action.CONFIRM_INSTALL` mostra um aviso com um único botão
OK e **aborta**. Com o instalador substituído, o aviso passa a ter OK e
Cancelar e o fluxo segue para a tela padrão do Android — o que é o que permite
a atualização automática do APK funcionar.

## `PackageInstaller` precisa de um receptor

Sem `INSTALL_PACKAGES` (privilegiada), o `commit()` da sessão não abre nada: ele
responde `STATUS_PENDING_USER_ACTION` com um Intent embutido que o app precisa
disparar. Sem esse receptor a sessão é criada e nada acontece na tela.

## Não existe motor de TTS

`settings get secure tts_default_synth` devolve `null` e não há pacote de TTS
instalado. Qualquer aviso falado tem que ser áudio pré-gravado.

## O GPS é bom

`dumpsys location`: TTFF médio de 1,0 s, precisão média de 3,85 m, usando
GPS + GLONASS + BeiDou + Galileo. O problema nunca foi o receptor.

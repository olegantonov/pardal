# O que a central da BYD bloqueia

Notas de engenharia reversa feitas na DiLink 3.0 do Dolphin Mini (Android 10,
build `BYD-AUTO/DiLink3.0/DiLink3.0:10/QKQ1.210910.001`). Valem para qualquer
app de terceiro nessa central, não só para o Pardal.

## `ssc_skip`: existe uma tela nativa que controla isso

O framework da BYD filtra o autostart de app de terceiro e loga como `ssc_skip`.
O sufixo `ignored !!!` é o descarte de fato:

```
BroadcastQueue: ssc_skip reciever for uid 10079 name = org.danielmarques.pardal,
                broadcast=android.intent.action.BOOT_COMPLETED
BroadcastQueue: ssc_skip reciever for uid 10079 name = org.danielmarques.pardal ignored !!!
```

**Não é uma trava do ROM: é uma preferência do usuário, e a central tem tela
para ela.**

```
adb shell am start -n com.byd.appstartmanagement/.frame.AppStartManagement
```

A tela se chama **"Desativar Inicialização Automática"** e lista todos os apps
com um interruptor. O rótulo é literal: **`LIG` quer dizer "inicialização
automática desativada"**, ou seja, o app é bloqueado. Quem deve subir sozinho
fica em **`DESL`**.

Isso explica por que `com.overdrive.app` sempre passou pelo filtro — ele estava
(e está) em `DESL`. Nunca houve truque no instalador dele. E os quatro apps que
apareciam com `ignored !!!` no boot (Google, Aurora Store, ABRP e este app)
estavam todos em `LIG`.

### O mecanismo, para quem quiser conferir

Desmontando `/system/framework/services.jar`, o trecho de `BroadcastQueue` é:

```java
if (isEnableFeature()                          // SystemProperties persist.sys.relatestart, default true
    && isCallerOrTargetAppUID(uid)             // uid >= 10000, isto é, app de terceiro
    && (!(isTargetAppSystemFlag(ai) || isCallerAppGranted(pkg))  // pkg != com.byd.media.autoplay
        || isContainedByBlacklist(pkg))
    && !isTargetAppEnabledStartedBy3rd(uid)    // <- é aqui que a tela entra
    && !isContainedByWhitelist(pkg)) {
    Slog.d("BroadcastQueue", "... ignored !!!");
    skip = true;
}
```

`isTargetAppEnabledStartedBy3rd(uid)` consulta um mapa `uid -> int` do
`AppOpsDataCachedService`: valor `1` bloqueia, `0` ou ausente libera. O mapa
persiste no provider `content://appops/settings` (servido por
`com.byd.providers.appops`), e quem grava nele é a tela do
`com.byd.appstartmanagement`, pelo binder `bg_datacache`
(`android.os.IAppOpsDataCachedManager`).

O mesmo filtro cobre `startServiceLocked`, `bindServiceLocked` e o start de
content provider — por isso todos os outros caminhos falhavam junto.

### O que não funciona (não repetir)

| Tentativa | Resultado |
|---|---|
| `settings {global,secure} ssc_whitelist` | não é lido pelo framework; a string sequer existe no `services.jar` |
| `dumpsys deviceidle whitelist +pacote` | persiste, mas não afeta o `ssc_skip` |
| `JobScheduler` com `setPersisted(true)` | o job não é restaurado depois do reboot |
| `AccessibilityService` | o `bindServiceLocked` cai no mesmo filtro |
| `content query --uri content://appops/settings` | o provider não é exportado |
| `service call bg_datacache ...` | `ACCESS_APPOPSDATA` é `signature`; só app do sistema |
| `setprop persist.sys.relatestart false` | desligaria o filtro inteiro, mas SELinux nega ao shell |

### Ao investigar boot, aumente o buffer de log antes

Os buffers vêm com 256 KiB: o `main` retém cerca de **um minuto** e o `system`
cerca de duas horas. Ou seja, depois de uma viagem o log do boot já rotacionou e
a ausência de uma linha não prova nada. Antes de reiniciar:

```bash
adb shell logcat -G 4M
```

Não persiste entre boots (`persist.logd.size` é negado ao shell), então
reaplique a cada sessão.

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

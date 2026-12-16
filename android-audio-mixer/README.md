# Mixer de áudio

Aplicativo Android **fora da Play Store**. Ele tenta registrar uma `AudioPolicy` de roteamento no processo **shell (UID 2000)** do Shizuku. Não há caminho de root, Magisk, priv-app nem assinatura de plataforma.

Um aplicativo comum, no UID do próprio pacote, **não** desvia a saída de outros aplicativos. Gravar uma preferência não é roteamento. Tocar uma cópia capturada noutro dispositivo também não é: o áudio original continua na saída que a política do sistema escolheu. Este projeto não faz isso.

## O que o roteamento faz

Quando o Shizuku está autorizado e o processo do user service confirma UID 2000 com `android.permission.MODIFY_AUDIO_ROUTING`, o serviço monta, por reflexão, uma `AudioPolicy` com um `AudioMix` para cada UID escolhido:

- `AudioMixingRule.RULE_MATCH_UID`
- `AudioMix.ROUTE_FLAG_RENDER`
- `AudioMix.Builder.setDevice(AudioDeviceInfo)`

`ROUTE_FLAG_LOOP_BACK` não é usado. Não há `AudioPlaybackCapture`, `MediaProjection`, `setPreferredDevice` num track deste app, nem `setCommunicationDevice`.

“Política registrada” significa que `AudioManager.registerAudioPolicy` devolveu sucesso e o status da policy ficou registrado. Não significa que o HAL abriu o dispositivo, nem que três saídas físicas estão tocando ao mesmo tempo.

A preferência fica no DataStore. Ela só vira rota depois dessa confirmação. Se o registro falha, a tela não marca a rota como registrada.

## O que não faz

- Não roteia no UID deste aplicativo.
- Não usa root. Se o Shizuku estiver em UID 0, a tela recusa e não registra mix.
- Não publica volume nem mudo por aplicativo. O slider é o `STREAM_MUSIC` do aparelho inteiro, o mesmo para todos.
- Não lista “está tocando” por heurística. O badge usa o UID devolvido por `getClientUid()` no processo shell. Se o callback vier anonimizado (UID 0), ninguém é associado a um pacote.
- Não promete alto-falante, Bluetooth e fone com fio ao mesmo tempo.
- Não tira chamada de voz do caminho de telefonia.

## Limite do HAL

Mesmo com a policy registrada, o `AudioPolicyManager` precisa achar um `DeviceDescriptor` do tipo e do endereço. Se o HAL não abre aquela saída, o registro volta erro (em geral operação inválida) e a tela mostra a recusa.

Três saídas físicas ao mesmo tempo **não são garantidas**. A política de fábrica manda a mídia para uma estratégia. Alto-falante interno e fone com fio ao mesmo tempo, ou dois Bluetooth com conteúdos diferentes, dependem do aparelho. Sucesso do `registerAudioPolicy` não é essa prova.

## Chamada de voz

O mix é de reprodução (`MIX_TYPE_PLAYERS`) casado pelo UID. Chamada de voz e `USAGE_VOICE_COMMUNICATION` seguem o dispositivo de comunicação / telefonia, não este caminho de mídia. Uma chamada de WhatsApp não passa a sair no dispositivo escolhido aqui só porque o mix de mídia foi registrado.

## Permissão que a imagem precisa dar ao shell

`MODIFY_AUDIO_ROUTING` é `signature|privileged|role`. Este APK não a declara e não pode recebê-la. Quem precisa tê-la é `com.android.shell` na imagem do aparelho. No AOSP atual o shell está na allowlist; um fabricante pode tirar isso.

Confira com o aparelho conectado:

```bash
adb shell dumpsys package com.android.shell
```

Procure `android.permission.MODIFY_AUDIO_ROUTING`. Se estiver ausente ou `granted=false`, o mixer mostra esta frase, na faixa vermelha e na notificação persistente, e **não** registra mix:

> Falha: o shell (UID 2000, pacote com.android.shell) não tem android.permission.MODIFY_AUDIO_ROUTING. A imagem deste aparelho não concede essa permissão ao shell. Nenhuma rota foi registrada.

## Instalar o Shizuku

O Shizuku (pacote `moe.shizuku.privileged.api`) sobe um processo com UID 2000 pela depuração sem fio ou pelo adb. Não é root.

1. Baixe o APK em [github.com/RikkaApps/Shizuku/releases](https://github.com/RikkaApps/Shizuku/releases) e instale.
2. Ative as opções do desenvolvedor (Ajustes, Sobre o telefone, sete toques no número da compilação).
3. Em Opções do desenvolvedor, ligue a depuração sem fio (Android 11 ou mais novo).
4. No Shizuku, use pareamento e início pela depuração sem fio. O sistema mostra o código e a porta.
5. Com cabo, o próprio Shizuku mostra o comando `adb` da versão instalada. Rode esse comando. Um formato antigo, se o arquivo existir, é `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`. Prefira o comando que a tela do Shizuku exibe.
6. Reiniciar o telefone derruba a sessão. É preciso iniciar o Shizuku de novo. Este mixer não segura o UID shell depois do reboot.
7. Abra o Mixer de áudio e toque em Autorizar.

Sem Shizuku instalado, sem ele em execução, ou sem autorização, a tela explica o motivo e nenhuma rota é aplicada.

## Como usar

1. A notificação “Estado do roteamento” fica enquanto o serviço em primeiro plano existir. O texto é o estado real: falha, ou quantos mixes foram registrados. Ela não diz que um aplicativo está num dispositivo se a policy não registrou.
2. Toque em Adicionar aplicativo e escolha a saída (alto-falante, fio, USB ou Bluetooth). “Saída do sistema (sem mix)” tira aquele UID da policy.
3. O chip **Registrada** só aparece quando o endpoint salvo é o que a última `AudioPolicy` aceitou. **Não registrada** com a linha “Preferência salva” significa que o DataStore guardou a escolha e o registro não aconteceu.
4. “Encerrar serviço e tirar a política” esvazia os mixes e mata o user service. A policy cai junto com o processo shell.

O inventário de dispositivos vem de `AudioManager.getDevices(GET_DEVICES_OUTPUTS)`: alto-falante, headset e fone com fio, USB, Bluetooth A2DP, Bluetooth LE, SCO (voz) e aparelho auditivo. SCO é o caminho de voz, não uma garantia de mídia.

## Compilar

minSdk 28 (Android 9): `AudioMix.setDevice(AudioDeviceInfo)`, `RULE_MATCH_UID` e `AudioPolicy` existem desde essa versão. `compileSdk` e `targetSdk` são 35. Não é um app de loja.

Na pasta `android-audio-mixer`:

```bash
export ANDROID_HOME=/caminho/do/sdk
./gradlew :app:assembleDebug
```

O APK de debug sai em `app/build/outputs/apk/debug/`. Instale com `adb install -r`. Não envie à Play Store: a policy usa API `@hide` / `@SystemApi` e depende do Shizuku.

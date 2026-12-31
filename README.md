# Nyx FF Panel

Painel flutuante Android com engine nativa de leitura/escrita de memória, scanner AOB, gerenciador de patches, ESP em canvas e aimbot por projeção de matriz de visão.

## Estrutura

| Arquivo | Papel |
| --- | --- |
| `app/src/main/cpp/memory.cpp` | `process_vm_readv/writev`, fallback `/proc/<pid>/mem` + ptrace, parser de `/proc/<pid>/maps`, AOB scan |
| `app/src/main/cpp/hook.cpp` | Registro de patches com backup/restore, thread de reaplicação, leitura de entidades e projeção world-to-screen |
| `app/src/main/cpp/native-lib.cpp` | Ponte JNI |
| `app/src/main/java/.../OverlayService.java` | Janela de controle arrastável + camada ESP fullscreen + loop de poll |
| `app/src/main/java/.../EspOverlayView.java` | Desenho de boxes, barra de vida, círculo de FOV e crosshair |
| `app/src/main/java/.../RootShell.java` | `su`, `pidof`, `input tap/swipe` |
| `app/src/main/assets/offsets.json` | Configuração de RVAs e patches por versão do jogo |

## Build

1. Abra `FreeFireXitPanel` no Android Studio (AGP 8.5.2, compileSdk 34, NDK 23+).
2. `Build > Generate Signed Bundle / APK > APK` (ou `./gradlew assembleDebug`).
3. Instale no dispositivo com root (Magisk), conceda `SYSTEM_ALERT_WINDOW` e notificações.
4. Abra o jogo, depois abra o painel e toque em `↻` para reanexar ao PID.

## Obtendo os offsets reais

Os valores em `offsets.json` são RVAs relativos à base de `libil2cpp.so`:

```
endereco_absoluto = module_base(pid, "libil2cpp.so") + rva
```

1. Extraia o `libil2cpp.so` do APK da versão instalada (APKSplit / dump com Frida: `Memory.dumpModule(...)`).
2. Abra no IDA/Ghidra e localize:
   - lista de entidades (`entity.list`), contagem (`entity.count`), stride (`entity.stride`)
   - offsets dentro da entidade: posição `Vector3` (`entity.pos`), vida (`entity.health`), time (`entity.team`), flag de vivo (`entity.alive`)
   - matriz view-projection 4x4 float, column-major (`view.matrix`)
   - instruções de recuo, multiplicador de velocidade e demais alvos de patch
3. Use o scanner AOB da engine para confirmar em memória sem depender de endereços fixos:

```java
long base = NativeBridge.moduleBase(pid, "libil2cpp.so");
long end  = NativeBridge.moduleEnd(pid, "libil2cpp.so");
long[] hits = NativeBridge.scanAob(pid, base, end, "F3 0F 11 ?? 90");
```

4. Preencha `rva = hits[0] - base` e os bytes de substituição em `patches`. Use `??` para preservar o byte original da posição.
5. Ajuste `entity.pointer_array`: `1` quando a lista guarda ponteiros para structs, `0` quando os structs são contíguos.

## Formato de patch

```
patch.<feature>.<id>=<rva>:<hex bytes>
```

Exemplo: `patch.norecoil.0=0x3A1F20:F3 0F 11 43 04 ?? 90`

`setFeature("norecoil", true)` aplica todos os patches da feature; `false` restaura os bytes originais. A thread de guarda reaplica automaticamente patches que o jogo sobrescreva a cada 150 ms.

## Notas técnicas do alvo

- O ACE roda em camada kernel e faz checagem de integridade de texto e detecção de `ptrace`/acesso anômalo a `/proc/<pid>/mem`. `process_vm_readv` evita marcar `TracerPid`, mas não substitui um driver próprio quando o alvo bloqueia leitura cross-process.
- Dano, posição autoritativa, hit confirmation e inventário são validados no servidor. Patches puramente client-side podem ser rejeitados ou revertidos pelo servidor independentemente do byte local.
- Aimbot por `input swipe` sintético depende de permissão de root e de o jogo aceitar eventos injetados nessa via.
- Cada atualização do jogo recompila `libil2cpp.so` e muda RVAs: re-dumpe e re-escanee a assinatura antes de rodar.

# Documentação do RCSX2

RCSX2 é um emulador de PlayStation 2 para Android (ARM64). A interface é em Kotlin + Jetpack Compose, e
o núcleo de emulação é o PCSX2 com os recompiladores ARM64 portados do ARMSX2. Licença: GPLv3.

| Guia | Para quê |
| --- | --- |
| [Arquitetura: como o app funciona](arquitetura.md) | Camadas, threads, o caminho de um jogo do toque até a tela, vídeo, áudio, controles, saves, telemetria |
| [Como o app foi construído](historico-de-construcao.md) | Os marcos, as decisões e os problemas difíceis que apareceram no caminho |
| [PCSX2 e ARMSX2 no RCSX2](pcsx2-e-armsx2.md) | Como o núcleo é usado: o fork, os 19 patches, o que veio do ARMSX2 e os contratos implícitos |
| [Build, release e testes](build-e-testes.md) | Compilar do zero, gerar o release assinado, testar no PC e no aparelho |
| [Componentes de terceiros](terceiros.md) | Todas as bibliotecas usadas, versões e licenças |

Outros documentos:

- `CLAUDE.md`: notas de trabalho do projeto (estado, comandos, regras, aparelho de teste).
- `core/pcsx2/arm64/ARMSX2-PORT.md`: notas técnicas do porte dos recompiladores, dentro do fork.

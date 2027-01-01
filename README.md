# Forja, um IDE Android para Android

Aplicação em Kotlin e Jetpack Compose para criar, editar, pré-visualizar e compilar aplicações Compose no telemóvel ou tablet.

## Obter o APK

**Sem computador:** cria um repositório no GitHub, envia o conteúdo desta pasta (incluindo `.github`) e abre o separador *Actions*. O fluxo *APK da Forja* corre os testes e deixa o APK em *Artifacts*.

**Com Android Studio:** abre a pasta, espera pela sincronização e carrega em *Run*. Precisa do SDK 35 e do JDK 17.

## O que faz

| Área | Funções |
|---|---|
| Editor | Realce de Kotlin, XML, JSON, YAML e TOML, separadores, fecho automático, indentação, anular e refazer, formatação, atalhos de teclado físico |
| Assistência | Autocompletar com imports automáticos, modelos rápidos (`comp`, `prev`, `state`, `vm`), erros de sintaxe, imports em falta ou a mais |
| Navegação | Ir para a definição, procurar utilizações, mudar nomes no projeto, estrutura, pesquisa com regex |
| Pré-visualização | Interativa e com estado, vários `@Preview`, tema escuro, rotação, quatro tamanhos de ecrã, escala de texto, inspeção de elementos com salto para o código |
| Projeto | Três modelos, importar e exportar ZIP, histórico local de cada ficheiro |
| Compilação | GitHub Actions com erros clicáveis, instalação do APK |
| Logcat | Registos com filtro |

## Limites

- A pré-visualização **interpreta** o código em vez de o compilar. Cobre os componentes habituais do Material 3, classes, ViewModel, StateFlow e NavHost com rotas em texto. Não executa `LaunchedEffect`, bibliotecas externas, animações nem imagens (`painterResource` aparece como um retângulo). O que não é suportado é assinalado.
- A análise de erros não verifica tipos. Esses erros só aparecem ao compilar.
- A compilação precisa de Internet e de uma conta GitHub. Em repositórios privados gasta minutos de Actions.
- Não há emulador, depurador com breakpoints, profiler nem editor de layouts XML.
- O Android só deixa uma aplicação ler os próprios registos. Para o Logcat mostrar os das tuas apps, corre uma vez num computador:
  `adb shell pm grant pt.forja.ide android.permission.READ_LOGS`

## Segurança

- O token do GitHub é cifrado com o Android Keystore e só é enviado para `api.github.com`.
- `debug.keystore` é uma chave pública de testes, igual em todos os projetos criados. Serve para instalar atualizações por cima. **Não a uses para publicar na Play Store.**

## Estrutura

- `core`: Kotlin puro, com testes. Parser, interpretador, análise, formatação, projetos e cliente do GitHub.
- `app`: interface Compose. `Renderer.kt` liga a árvore interpretada aos componentes reais.

Para suportar mais um componente na pré-visualização, junta os parâmetros em `Library.kt` e o desenho em `Renderer.kt`.

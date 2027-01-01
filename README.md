# Forja, um IDE Android para Android

Aplicação em Kotlin e Jetpack Compose para criar, editar, pré-visualizar e compilar aplicações Compose no telemóvel ou tablet.

## Obter o APK

**Sem computador:** cria um repositório no GitHub, envia o conteúdo desta pasta (incluindo `.github`) e abre o separador *Actions*. O fluxo *APK da Forja* corre os testes e deixa o APK em *Artifacts*.

**Com Android Studio:** abre a pasta, espera pela sincronização e carrega em *Run*. Precisa do SDK 35 e do JDK 17. Também compila no Android Code Studio ou no AndroidIDE.

## Primeira abertura

Um assistente pede o acesso a todos os ficheiros (opcional) e descarrega as ferramentas de compilação, cerca de 260 MB, com o progresso num terminal. A descarga continua de onde parou e cada ficheiro é comparado com a assinatura SHA-256 gravada em `Tools.kt`. Depois disso a compilação não usa Internet.

## O que faz

| Área | Funções |
|---|---|
| Editor | Realce de Kotlin, XML, JSON, YAML e TOML, separadores, fecho automático, indentação, anular e refazer, formatação, procurar e substituir, ocorrências e parênteses realçados, amostras de cor, atalhos de teclado físico |
| Assistência | O compilador de Kotlin corre em segundo plano: erros de tipos e de sintaxe, regras do Compose, sugestões com membros, extensões, argumentos com nome e variáveis em strings, parâmetros da chamada, correções com um toque (importar, converter, criar função, implementar membros, completar `when`, `@OptIn`…) |
| 💡 Ações | Lâmpada na linha do cursor (ou `Alt+Enter`): corrigir erros, envolver com Box/Column/Row, retirar o widget de fora, extrair textos para `strings.xml`, criar `@Preview`, juntar `modifier`, `remember`, converter `if` em `when`, nomes nos argumentos e mais |
| Painéis | Uma barra com o estado da compilação abre a saída, os registos, os problemas e o terminal: arrasta-se para cima e para baixo e fica onde a largares. Com o teclado aberto dá lugar aos símbolos |
| Refactoring | Mudar nomes no projeto, extrair variável, envolver com, organizar imports, alargar a seleção |
| Navegação | Ir para a definição, procurar utilizações, tipo e assinatura, estrutura, pesquisa com regex |
| Pré-visualização | Interativa e com estado, vários `@Preview`, tema escuro, rotação, quatro tamanhos de ecrã, escala de texto, inspeção de elementos com salto para o código |
| Projeto | Galeria com 15 ecrãs, 9 em Compose e 6 em Kotlin puro (sem Compose nem bibliotecas), que se experimentam antes de criar, importar e exportar ZIP, histórico local de cada ficheiro com comparação |
| Compilação | No próprio telemóvel, sem Internet, com saída em direto, tarefas reaproveitadas quando nada mudou, erros clicáveis, instalação e abertura automática. GitHub Actions como alternativa |
| Ferramentas | Procurar em todo o lado, substituir no projeto, inspeção de código, TODO, marcadores, recursos, ícones vetoriais e ícone da app, seletor de cor com contraste, extrair texto para recurso, estrutura do projeto e permissões, analisador de APK |
| Criar | "+" em cada pasta: propõe os ficheiros e pastas que fazem sentido ali, com nome e estrutura prontos. 23 modelos Kotlin, recursos Android, JSON para data classes com leitura, tema Material 3 claro e escuro a partir de uma cor |
| Publicar | Traduções com o que falta, análise de stack traces com explicação e salto para o código, chave própria e APK de publicação assinado |
| Terminal | Shell do Android com `java`, `kotlinc`, `aapt2`, `d8` e os comandos `forja instalar` e `forja compilar` |
| Registos | Os da app em desenvolvimento, enviados por ela, com níveis, filtro, avisos de falha e salto para o código |

## Limites

- A pré-visualização **interpreta** o código em vez de o compilar. Cobre os componentes habituais do Material 3, classes, ViewModel, StateFlow e NavHost com rotas em texto. Não executa `LaunchedEffect`, bibliotecas externas, animações nem imagens (`painterResource` aparece como um retângulo). O que não é suportado é assinalado.
- O terminal não é um pseudo-terminal: programas de ecrã inteiro, como `vi` ou `top`, não funcionam. Não há `apt` nem `git`.
- A análise completa precisa das ferramentas instaladas e usa até 640 MB de memória; para durante a compilação e quando sais da app. Sem ela, há uma análise rápida só de texto.
- Não há dobragem de código nem depuração com breakpoints.
- O compilador offline só existe para ARM de 64 bits. Ocupa cerca de 320 MB depois de instalado.
- Offline só há as bibliotecas dos modelos (Compose, Material 3, ícones, Activity, Lifecycle, Navigation, corrotinas) e ficheiros `.jar` em `app/libs`. As versões são as que vêm com a Forja. Para outras, usa *Compilar no GitHub*, que precisa de conta e, em repositórios privados, gasta minutos de Actions.
- O compilador offline lê valores simples de `app/build.gradle.kts`, mas não executa Gradle: não há kapt, KSP, vários módulos nem variantes.
- O APK de publicação não passa pelo R8 e não há `.aab`, que o Google Play exige para apps novas.
- Não há emulador, depurador com breakpoints, profiler nem editor de layouts XML.
- As apps compiladas para testar no telemóvel incluem uma classe pequena, `pt.forja.registo.Registo`, que envia os registos ao IDE. Não vai nas compilações do GitHub nem no APK de *Assinar APK*. Para ver todo o logcat do sistema, corre uma vez num computador:
  `adb shell pm grant pt.forja.ide android.permission.READ_LOGS`

## Segurança

- O token do GitHub é cifrado com o Android Keystore e só é enviado para `api.github.com`.
- `debug.keystore` é uma chave pública de testes, igual em todos os projetos criados. Serve para instalar atualizações por cima. **Não a uses para publicar.** Para isso usa *Assinar APK*.
- A chave criada em *Assinar APK* fica na pasta privada da Forja, cifrada com a palavra-passe, que nunca é guardada. Não entra no ZIP exportado nem no GitHub. Sem uma cópia, perde-se ao desinstalar.

## Software descarregado

O fluxo *Publicar ferramentas* cria uma *release* quando muda `toolchain/VERSAO`; a seguir é preciso atualizar as assinaturas em `Tools.kt`. Inclui OpenJDK 17 e aapt2 (binários do [Termux](https://github.com/termux/termux-packages)), compilador de Kotlin, R8, apksig, e AndroidX, cada um com a sua licença. O Android SDK é descarregado diretamente da Google.

## Estrutura

- `core`: Kotlin puro, com testes. Inspeções, recursos, APK e diferenças, parser, interpretador, análise, formatação, projetos e cliente do GitHub.
- `builder`: compila um projeto sem Gradle. Corre no Java incluído na app.
- `toolchain`: monta o pacote de ferramentas e prova-o num emulador.
- `app`: interface Compose. `Renderer.kt` liga a árvore interpretada aos componentes reais.

Para suportar mais um componente na pré-visualização, junta os parâmetros em `Library.kt` e o desenho em `Renderer.kt`.

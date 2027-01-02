# Forja, um IDE Android para Android

Aplicação em Kotlin e Jetpack Compose para criar, editar, pré-visualizar e compilar aplicações Compose no telemóvel ou tablet.

## Obter o APK

**Sem computador:** cria um repositório no GitHub, envia o conteúdo desta pasta (incluindo `.github`) e abre o separador *Actions*. O fluxo *APK da Forja* corre os testes e deixa o APK em *Artifacts*.

**Com Android Studio:** abre a pasta, espera pela sincronização e carrega em *Run*. Precisa do SDK 35 e do JDK 17. Também compila no Android Code Studio ou no AndroidIDE.

## Primeira abertura

Um assistente pede o acesso a todos os ficheiros (opcional) e descarrega as ferramentas de compilação, cerca de 260 MB, com o progresso num terminal. A descarga continua de onde parou e cada ficheiro é comparado com a assinatura SHA-256 gravada em `Tools.kt`. Depois disso a compilação só usa Internet para descarregar, uma única vez, bibliotecas que o projeto peça e ainda faltem.

## O que faz

| Área | Funções |
|---|---|
| Editor | Realce de Kotlin, XML, JSON, YAML e TOML, separadores, fecho automático de parênteses, chavetas, aspas e `<>` (também à volta do que está selecionado), indentação, anular e refazer, formatação, procurar e substituir, ocorrências e parênteses realçados, amostras de cor, atalhos de teclado físico |
| Assistência | O compilador de Kotlin corre em segundo plano: erros de tipos e de sintaxe, regras do Compose, sugestões com membros, extensões, argumentos com nome e variáveis em strings, parâmetros da chamada, correções com um toque (importar, converter, criar função, implementar membros, completar `when`, `@OptIn`…) |
| XML | Sugestões em layouts, manifesto, valores, drawables, menus, animações e navegação: elementos, atributos que cada vista aceita (conforme o layout que a contém), valores, recursos do projeto com amostra de cor, permissões, classes e estilos. Os atributos `app:` vêm das bibliotecas do projeto, depois de descarregadas. Fecha as tags, põe as aspas e o `xmlns`, muda as duas pontas de uma tag ao mesmo tempo, formata e comenta. Descreve cada atributo e avisa do que não existe, está repetido ou no sítio errado, com correção de um toque |
| 💡 Ações | Lâmpada na linha do cursor (ou `Alt+Enter`): corrigir erros, envolver com Box/Column/Row, retirar o widget de fora, extrair textos para `strings.xml`, criar `@Preview`, juntar `modifier`, `remember`, converter `if` em `when`, nomes nos argumentos e mais |
| Línguas | A interface está em português, português do Brasil e inglês, conforme a língua do telemóvel (inglês em todas as outras) ou a escolhida para a Forja nas definições do Android 13 ou superior. Os textos estão em `app/src/main/res/values*/strings.xml` e leem-se com `tr(R.string.…)`; um teste confirma que nada fica por traduzir |
| Árvore | Vista **Android**, como no Android Studio: `manifests`, `kotlin+java` com os pacotes numa linha, `res` com as versões de cada recurso juntas e `Gradle Scripts` com a função de cada ficheiro. A vista **Projeto** mostra as pastas do disco |
| Painéis | Uma barra com o estado da compilação abre a saída, os registos, os problemas e o terminal: arrasta-se para cima e para baixo e fica onde a largares. Com o teclado aberto dá lugar aos símbolos |
| Continuar | Ao abrir, a Forja volta ao projeto, aos ficheiros abertos e ao sítio do cursor onde ficaste. O botão Voltar sai sem fechar o projeto; *Fechar*, no menu, volta à lista |
| Terminal | Pseudo-terminal: o `vi`, o `top` e outros programas de ecrã inteiro funcionam, com CTRL, ESC e setas. O comando `git` está incluído (`git help`) |
| Refactoring | Mudar nomes no projeto, extrair variável, envolver com, organizar imports, alargar a seleção |
| Navegação | Ir para a definição, procurar utilizações, tipo e assinatura, estrutura, pesquisa com regex |
| Pré-visualização | Interativa e com estado, vários `@Preview`, tema escuro, rotação, quatro tamanhos de ecrã, escala de texto, inspeção de elementos com salto para o código. Muda texto, letra, cor, margens e tamanho com toques, e move, duplica ou apaga elementos: o código acompanha |
| Projeto | Galeria com 16 modelos: 9 ecrãs em Compose, que se experimentam antes de criar, 6 apps em Kotlin puro e um programa de consola que corre no terminal, com os argumentos que quiseres, importar e exportar ZIP, histórico local de cada ficheiro com comparação |
| Bibliotecas | Room, Hilt, Retrofit, Ktor, Coil e outras com um toque, ou qualquer uma do Maven Central, da Google ou do JitPack. Descarregadas uma vez, servem para todos os projetos e funcionam sem Internet. KSP, serialização e parcelize incluídos |
| Depurar | Pontos de paragem no número da linha, variáveis, avanço linha a linha, entrar e sair de funções, contagem de recomposições |
| Testes | Testes unitários JUnit 4 no telemóvel, um a um ou todos, com salto para a linha que falhou |
| Git | Preparar ficheiros, commits e refazer o último, diferenças, histórico do projeto e de cada ficheiro, autores de cada linha, ramos, juntar e reaplicar, conflitos, anular e copiar commits, guardar de lado, etiquetas, vários remotos, clonar, enviar e receber, sem o programa `git`. Ao abrir, pergunta ao servidor o que há de novo e mostra no histórico os commits por receber e por enviar |
| Variantes | Cada combinação de `productFlavors` e `buildTypes`, com identificador, versão, `BuildConfig`, código, recursos e manifesto próprios. Escolhe-se no menu lateral, onde também se cria um tipo de testes ou um sabor |
| Assistente | Perguntas a um modelo Claude sobre o projeto, com a tua chave da API, e aplicação das alterações propostas |
| Compilação | No próprio telemóvel, com vários módulos, saída em direto, tarefas reaproveitadas quando nada mudou, código novo aplicado sem reinstalar (Android 8.1 ou superior), erros clicáveis, instalação e abertura automática. GitHub Actions como alternativa |
| Segundo plano | A compilação continua com a Forja fora do ecrã, com o ecrã apagado ou depois de a tirares dos recentes. Uma notificação mostra o passo, o progresso e o botão *Parar*; no fim diz se está instalado, se falta confirmares ou quantos erros há e onde, e um toque abre a app ou a linha do erro |
| Ferramentas | Procurar em todo o lado, substituir no projeto, inspeção de código, TODO, marcadores, recursos, ícones vetoriais e ícone da app, seletor de cor com contraste, extrair texto para recurso, estrutura do projeto e permissões, analisador de APK |
| Criar | "+" em cada pasta: propõe os ficheiros e pastas que fazem sentido ali, com nome e estrutura prontos. 23 modelos Kotlin, recursos Android, JSON para data classes com leitura, tema Material 3 claro e escuro a partir de uma cor |
| Publicar | Traduções com o que falta, análise de stack traces com explicação e salto para o código, chave própria, APK e `.aab` para o Google Play, com R8 |
| Terminal | Shell do Android com `java`, `kotlinc`, `aapt2`, `d8` e os comandos `forja instalar` e `forja compilar` |
| Registos | Os da app em desenvolvimento, enviados por ela, com níveis, filtro, avisos de falha e salto para o código |

## Limites

- A pré-visualização **interpreta** o código em vez de o compilar. Cobre os componentes habituais do Material 3, classes, ViewModel, StateFlow e NavHost com rotas em texto. Não executa `LaunchedEffect`, bibliotecas externas, animações nem imagens (`painterResource` aparece como um retângulo). O que não é suportado é assinalado.
- O terminal não é um pseudo-terminal: programas de ecrã inteiro, como `vi` ou `top`, não funcionam. Não há `apt` nem `git`.
- A análise completa precisa das ferramentas instaladas e usa até 640 MB de memória; para durante a compilação e quando sais da app. Sem ela, há uma análise rápida só de texto.
- Não há dobragem de código.
- Fora do ecrã, o Android não deixa abrir o instalador nem outra app: a Forja avisa e continua quando tocares na notificação. Alguns fabricantes fecham apps mesmo com um serviço ativo; nesses, tira a Forja da poupança de bateria.
- O compilador offline só existe para ARM de 64 bits. Ocupa cerca de 320 MB depois de instalado.
- As bibliotecas que vêm com a Forja (Compose, Material 3, Activity, Lifecycle, Navigation, corrotinas) usam sempre a versão dela, mesmo que peças outra; a compilação avisa. As outras precisam de Internet na primeira vez.
- O compilador é o Kotlin 2.0.21 e o SDK 35: bibliotecas feitas para versões mais novas podem não compilar.
- `app/build.gradle.kts` é lido, não executado: funcionam as formas habituais (dependências, catálogo de versões, módulos, `buildConfigField`, KSP, variantes), não há lógica própria. São ignorados `resValue` e as dependências só de uma variante, como `gratisImplementation`. `kapt` é tratado como KSP. Os módulos são compilados em conjunto.
- O R8 só corre com `isMinifyEnabled = true` e precisa de bastante memória.
- O depurador muda o código compilado para poder parar: serve para o código do projeto, não para o das bibliotecas. Não há profiler nem editor de layouts XML.
- Os testes unitários correm em Java: o que usar classes do Android só funciona com substitutos. Não há testes instrumentados.
- As apps compiladas para testar no telemóvel incluem duas classes pequenas, em `pt.forja.registo`, que enviam os registos ao IDE, aplicam código novo e param nos pontos de paragem. Não vai nas compilações do GitHub nem no APK de *Assinar APK*. Para ver todo o logcat do sistema, corre uma vez num computador:
  `adb shell pm grant pt.forja.ide android.permission.READ_LOGS`

## Segurança

- Com o assistente, o código do projeto, os erros e o fim da última compilação falhada são enviados para `api.anthropic.com`, só quando perguntas. A chave é cifrada com o Android Keystore.
- As bibliotecas são descarregadas por HTTPS e comparadas com a soma SHA-1 que o repositório publica.
- O token do GitHub é cifrado com o Android Keystore e só é enviado para `api.github.com` e, no Git, para `github.com`.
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
